"""
Today's List sync. The view a device sees is Muse's last snapshot with the
not-yet-applied Folio changes laid over it. Changes are never edited in place,
so one that arrives while Muse is syncing cannot be lost.
"""
import json
from datetime import datetime, timedelta, timezone
from typing import Optional

from sqlalchemy.orm import Session

from ..models.today import TodayChangeRequest, TodayPush
from ..models.today_schema import TodayChange, TodaySnapshot

IST = timezone(timedelta(hours=5, minutes=30))  # Asia/Kolkata has no DST
CREATING_TYPES = ("add", "commitment")
APPLIED_RETENTION = timedelta(days=7)


class ChangeError(ValueError):
    """The change request cannot be applied to the current list."""


def today_ist() -> str:
    return datetime.now(IST).strftime("%Y-%m-%d")


def _pending(db: Session, user_id: int) -> list[TodayChange]:
    return (
        db.query(TodayChange)
        .filter(TodayChange.user_id == user_id, TodayChange.applied_at.is_(None))
        .order_by(TodayChange.id)
        .all()
    )


def _target_id(change: TodayChange) -> int:
    """A task Muse has not created yet is shown with the negated id of its add change."""
    return -change.add_change_id if change.add_change_id else change.task_id


def build_view(db: Session, user_id: int) -> dict:
    today = today_ist()
    snapshot = db.get(TodaySnapshot, user_id)
    data = json.loads(snapshot.payload) if snapshot else {}
    is_synced = bool(snapshot and snapshot.list_date == today)

    tasks = [dict(t) for t in data.get("tasks", [])] if is_synced else []
    tasks.sort(key=lambda t: (t.get("sortOrder", 0), t.get("id", 0)))

    commitments = [dict(c) for c in data.get("commitments", [])]
    if not is_synced:
        # Yesterday's "today" flags no longer apply
        for commitment in commitments:
            commitment["addedToday"] = False
            commitment["doneToday"] = False
    done_before = {c["kind"]: c.get("doneToday", False) for c in commitments}

    pending = _pending(db, user_id)
    for change in pending:
        payload = json.loads(change.payload)
        if change.change_type == "toggle":
            for task in tasks:
                if task["id"] == _target_id(change):
                    task["done"] = payload["done"]
        elif change.change_type == "move":
            # A move made on an earlier day moved the task onto today
            if change.list_date == today:
                tasks = [t for t in tasks if t["id"] != _target_id(change)]
        elif change.list_date == today or payload.get("date") == today:
            last_order = max((t.get("sortOrder", 0) for t in tasks), default=0)
            kind = payload.get("kind")
            commitment = next((c for c in commitments if c["kind"] == kind), None)
            if change.change_type == "commitment":
                if not commitment or commitment.get("addedToday"):
                    continue
                commitment["addedToday"] = True
            tasks.append({
                "id": -change.id,
                "clientId": change.client_id,
                "date": today,
                "title": commitment["label"] if commitment else payload.get("title", ""),
                "note": payload.get("note", ""),
                "timeLabel": payload.get("timeLabel", ""),
                "category": "This week" if commitment else payload.get("category", "Today"),
                "kind": kind,
                "source": "manual",
                "done": False,
                "sortOrder": last_order + 10,
            })

    for commitment in commitments:
        of_kind = [t for t in tasks if t.get("kind") == commitment["kind"]]
        if of_kind:
            is_done = any(t["done"] for t in of_kind)
            was_done = done_before.get(commitment["kind"], False)
            commitment["doneThisWeek"] = max(0, commitment.get("doneThisWeek", 0) + int(is_done) - int(was_done))
            commitment["doneToday"] = is_done
            commitment["addedToday"] = True

    synced_at: Optional[str] = None
    if snapshot and snapshot.synced_at:
        moment = snapshot.synced_at
        if moment.tzinfo is None:
            moment = moment.replace(tzinfo=timezone.utc)
        synced_at = moment.astimezone(IST).isoformat()

    return {
        "date": today,
        "isSynced": is_synced,
        "syncedAt": synced_at,
        "tasks": tasks,
        "doneCount": sum(1 for t in tasks if t["done"]),
        "totalCount": len(tasks),
        "nextTask": next((t for t in tasks if not t["done"]), None),
        "commitments": commitments,
        "pendingCount": len(pending),
    }


def _resolve_target(db: Session, user_id: int, request: TodayChangeRequest) -> tuple[Optional[int], Optional[int]]:
    """Returns (task_id, add_change_id) for a toggle or move."""
    created = None
    if request.targetClientId:
        created = db.query(TodayChange).filter(
            TodayChange.user_id == user_id, TodayChange.client_id == request.targetClientId
        ).first()
        if not created:
            raise ChangeError("The task this change refers to was never received")
    elif request.taskId is None:
        raise ChangeError("taskId is required")
    elif request.taskId > 0:
        return request.taskId, None
    else:
        created = db.query(TodayChange).filter(
            TodayChange.user_id == user_id, TodayChange.id == -request.taskId
        ).first()

    if not created or created.change_type not in CREATING_TYPES:
        raise ChangeError("That task is no longer on the list; refresh and try again")
    if created.muse_task_id:
        return created.muse_task_id, None
    return None, created.id


def add_change(db: Session, user_id: int, request: TodayChangeRequest) -> None:
    """Queues one change made in Folio. Repeating a clientId does nothing."""
    exists = db.query(TodayChange.id).filter(
        TodayChange.user_id == user_id, TodayChange.client_id == request.clientId
    ).first()
    if exists:
        return

    task_id = add_change_id = None
    payload: dict = {}
    if request.type in ("toggle", "move"):
        task_id, add_change_id = _resolve_target(db, user_id, request)
        if request.type == "toggle":
            if request.done is None:
                raise ChangeError("done is required for a toggle")
            payload = {"done": request.done}
        # The newest toggle wins, and moving a task resets it to not done
        db.query(TodayChange).filter(
            TodayChange.user_id == user_id,
            TodayChange.applied_at.is_(None),
            TodayChange.change_type == "toggle",
            TodayChange.task_id == task_id,
            TodayChange.add_change_id == add_change_id,
        ).delete(synchronize_session=False)
    elif request.type == "add":
        title = (request.title or "").strip()
        if not title:
            raise ChangeError("title is required")
        payload = {
            "title": title,
            "note": request.note,
            "timeLabel": request.timeLabel,
            "category": request.category.strip() or "Today",
            "date": request.date,
        }
    else:
        if not request.kind:
            raise ChangeError("kind is required")
        payload = {"kind": request.kind, "date": request.date}

    db.add(TodayChange(
        user_id=user_id,
        client_id=request.clientId,
        change_type=request.type,
        task_id=task_id,
        add_change_id=add_change_id,
        payload=json.dumps(payload),
        list_date=request.date,
    ))
    db.commit()


def list_changes(db: Session, user_id: int) -> dict:
    """What Muse still has to apply, in the order to apply it."""
    today = today_ist()
    pending = _pending(db, user_id)
    ticked = {
        c.add_change_id for c in pending
        if c.change_type == "toggle" and c.add_change_id and json.loads(c.payload)["done"]
    }
    dropped: set[int] = set()
    changes = []
    for change in pending:
        # An unticked "+ Add to today" from a past day is dropped, with anything that depends on it
        is_expired = (
            change.change_type == "commitment" and change.list_date < today and change.id not in ticked
        )
        if is_expired or change.add_change_id in dropped:
            dropped.add(change.id)
            db.delete(change)
            continue
        payload = json.loads(change.payload)
        # A late-night add that was never ticked belongs on today's list, not a finished day
        if change.change_type == "add" and payload["date"] < today and change.id not in ticked:
            payload["date"] = today
        changes.append({
            "changeId": change.id,
            "type": change.change_type,
            "madeOn": change.list_date,
            "taskId": change.task_id,
            "addChangeId": change.add_change_id,
            **payload,
        })
    db.commit()
    # Adding a task can make Muse generate the new day, carrying over anything not yet ticked.
    # So changes to existing tasks go first; the rest keep their order, after what they depend on.
    changes.sort(key=lambda c: c["type"] in CREATING_TYPES or c["addChangeId"] is not None)
    return {"today": today, "changes": changes}


def store_snapshot(db: Session, user_id: int, push: TodayPush) -> None:
    """Saves Muse's list and marks the changes it applied, in one transaction."""
    now = datetime.now(timezone.utc)
    ids = {item.changeId: item.taskId for item in push.applied}
    if ids:
        rows = db.query(TodayChange).filter(
            TodayChange.user_id == user_id, TodayChange.id.in_(list(ids))
        ).all()
        for row in rows:
            row.applied_at = now
            if row.change_type in CREATING_TYPES:
                if not ids[row.id]:
                    db.rollback()
                    raise ChangeError(f"applied change {row.id} created a task, so its taskId is required")
                row.muse_task_id = ids[row.id]
        db.flush()
        # Point later changes at the real id of the task Muse just created
        for row in rows:
            if row.muse_task_id:
                db.query(TodayChange).filter(
                    TodayChange.user_id == user_id,
                    TodayChange.applied_at.is_(None),
                    TodayChange.add_change_id == row.id,
                ).update({"task_id": row.muse_task_id, "add_change_id": None}, synchronize_session=False)

    snapshot = db.get(TodaySnapshot, user_id)
    if not snapshot:
        snapshot = TodaySnapshot(user_id=user_id)
        db.add(snapshot)
    snapshot.list_date = push.date
    snapshot.payload = json.dumps({
        "tasks": [t.model_dump() for t in push.tasks],
        "commitments": [c.model_dump() for c in push.commitments],
    })
    snapshot.synced_at = now

    db.query(TodayChange).filter(
        TodayChange.user_id == user_id, TodayChange.applied_at < now - APPLIED_RETENTION
    ).delete(synchronize_session=False)
    db.commit()
