"""
Today's List API.

Two kinds of caller:
  - Muse, through a custom connector, with FOLIO_MUSE_API_KEY. It reads pending
    changes and pushes the list. The list belongs to FOLIO_MUSE_USER_EMAIL.
  - Folio itself, with the Supabase login or a "fwt_" token that only works here,
    so the home-screen widget never holds the login session.
"""
import hashlib
import hmac
import os
import secrets

from fastapi import APIRouter, Depends, HTTPException, Security
from fastapi.security import APIKeyHeader, HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy.orm import Session

from ..models import schema
from ..models.database import get_db
from ..models.today import TodayChangeRequest, TodayPush
from ..models.today_schema import TodayToken
from ..services import today_service
from ..utils.auth_deps import get_current_user_id

router = APIRouter(prefix="/api/today", tags=["Today"])

TOKEN_PREFIX = "fwt_"
MIN_API_KEY_LENGTH = 32

bearer = HTTPBearer(auto_error=False)
api_key_header = APIKeyHeader(name="X-API-Key", auto_error=False)


def _hash(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()


def get_device_user_id(
    credentials: HTTPAuthorizationCredentials = Security(bearer),
    db: Session = Depends(get_db),
) -> int:
    if not credentials:
        raise HTTPException(status_code=401, detail="Not signed in")
    if not credentials.credentials.startswith(TOKEN_PREFIX):
        return get_current_user_id(credentials, db)
    row = db.query(TodayToken).filter(TodayToken.token_hash == _hash(credentials.credentials)).first()
    if not row:
        raise HTTPException(status_code=401, detail="Widget token was revoked")
    return row.user_id


def get_muse_user_id(
    header_key: str = Security(api_key_header),
    credentials: HTTPAuthorizationCredentials = Security(bearer),
    db: Session = Depends(get_db),
) -> int:
    expected = os.environ.get("FOLIO_MUSE_API_KEY", "")
    email = os.environ.get("FOLIO_MUSE_USER_EMAIL", "")
    # Fails closed: a missing or short key disables Muse access
    if len(expected) < MIN_API_KEY_LENGTH or not email:
        raise HTTPException(status_code=503, detail="Muse sync is not configured on this server")
    given = header_key or (credentials.credentials if credentials else "")
    if not hmac.compare_digest(given.encode(), expected.encode()):
        raise HTTPException(status_code=401, detail="Invalid API key")
    user = db.query(schema.User).filter(schema.User.email == email).first()
    if not user:
        raise HTTPException(status_code=404, detail="Sign in to Folio once before Muse syncs")
    return user.id


@router.get("")
def read_today(user_id: int = Depends(get_device_user_id), db: Session = Depends(get_db)):
    """Today's list (Asia/Kolkata) with changes still waiting for Muse already applied."""
    return today_service.build_view(db, user_id)


@router.put("")
def replace_today(push: TodayPush, user_id: int = Depends(get_muse_user_id), db: Session = Depends(get_db)):
    """Muse: send get-today's JSON, plus `applied` for every change you have just made in the space."""
    try:
        today_service.store_snapshot(db, user_id, push)
    except today_service.ChangeError as error:
        raise HTTPException(status_code=422, detail=str(error))
    return {"stored": len(push.tasks), "applied": len(push.applied)}


@router.get("/changes")
def read_changes(user_id: int = Depends(get_muse_user_id), db: Session = Depends(get_db)):
    """Muse: the changes made in Folio that the space has not applied yet. Apply them in the order given."""
    return today_service.list_changes(db, user_id)


@router.post("/changes")
def create_change(
    request: TodayChangeRequest,
    user_id: int = Depends(get_device_user_id),
    db: Session = Depends(get_db),
):
    try:
        today_service.add_change(db, user_id, request)
    except today_service.ChangeError as error:
        raise HTTPException(status_code=422, detail=str(error))
    return today_service.build_view(db, user_id)


@router.post("/tokens")
def create_token(user_id: int = Depends(get_current_user_id), db: Session = Depends(get_db)):
    """Issues a token for this device's widget. Only the Supabase login can call this."""
    token = TOKEN_PREFIX + secrets.token_urlsafe(32)
    db.add(TodayToken(user_id=user_id, token_hash=_hash(token)))
    db.commit()
    return {"token": token}


@router.delete("/tokens")
def delete_token(
    credentials: HTTPAuthorizationCredentials = Security(bearer),
    db: Session = Depends(get_db),
):
    """Revokes the widget token used to call this."""
    if not credentials or not credentials.credentials.startswith(TOKEN_PREFIX):
        raise HTTPException(status_code=401, detail="Send the widget token to revoke it")
    db.query(TodayToken).filter(TodayToken.token_hash == _hash(credentials.credentials)).delete()
    db.commit()
    return {"status": "revoked"}
