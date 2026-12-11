"""
Tables for Today's List. Muse owns the list; Folio keeps the last copy Muse pushed
plus a queue of changes made in Folio that Muse has not applied yet.
"""
from sqlalchemy import Column, Integer, String, ForeignKey, DateTime, Text, UniqueConstraint, text
from sqlalchemy.sql import func

from .database import Base


class TodaySnapshot(Base):
    __tablename__ = "today_snapshots"

    user_id = Column(Integer, ForeignKey("users.id"), primary_key=True)
    list_date = Column(String, nullable=False)  # YYYY-MM-DD, Asia/Kolkata
    payload = Column(Text, nullable=False)  # JSON: tasks and commitments
    synced_at = Column(DateTime(timezone=True), server_default=func.now())


class TodayChange(Base):
    __tablename__ = "today_changes"
    # Ids must never be reused: Muse acknowledges changes by id
    __table_args__ = (
        UniqueConstraint("user_id", "client_id", name="uq_today_changes_client"),
        {"sqlite_autoincrement": True},
    )

    id = Column(Integer, primary_key=True)
    user_id = Column(Integer, ForeignKey("users.id"), nullable=False, index=True)
    client_id = Column(String, nullable=False)  # set by the device so retries are ignored
    change_type = Column(String, nullable=False)  # toggle | move | add | commitment
    task_id = Column(Integer, nullable=True)  # Muse task id the change targets
    add_change_id = Column(Integer, nullable=True)  # target is a task Muse has not created yet
    muse_task_id = Column(Integer, nullable=True)  # id Muse gave to an applied add
    payload = Column(Text, nullable=False, default="{}")
    list_date = Column(String, nullable=False)
    created_at = Column(DateTime(timezone=True), server_default=func.now())
    applied_at = Column(DateTime(timezone=True), nullable=True)


class TodayToken(Base):
    __tablename__ = "today_tokens"

    id = Column(Integer, primary_key=True)
    user_id = Column(Integer, ForeignKey("users.id"), nullable=False, index=True)
    token_hash = Column(String, nullable=False, unique=True)
    created_at = Column(DateTime(timezone=True), server_default=func.now())


def enable_row_level_security(engine) -> None:
    """Closes these tables to Supabase's public REST API; the backend's own role is unaffected."""
    if engine.dialect.name != "postgresql":
        return
    with engine.begin() as connection:
        for table in (TodaySnapshot, TodayChange, TodayToken):
            connection.execute(text(f"ALTER TABLE {table.__tablename__} ENABLE ROW LEVEL SECURITY"))
