"""Request bodies for the Today's List API. Field names match Muse's get-today JSON."""
from typing import List, Literal, Optional

from pydantic import BaseModel, Field


class TodayTask(BaseModel):
    id: int
    date: str
    title: str
    note: Optional[str] = ""
    timeLabel: Optional[str] = ""
    category: Optional[str] = ""
    kind: Optional[str] = None
    source: Optional[str] = None
    done: bool
    sortOrder: int = 0


class TodayCommitment(BaseModel):
    kind: str
    label: str
    doneThisWeek: int = 0
    target: Optional[int] = None
    addedToday: bool = False
    doneToday: bool = False


class AppliedChange(BaseModel):
    changeId: int
    taskId: Optional[int] = Field(None, description="Required for add and commitment changes: the new task's id")


class TodayPush(BaseModel):
    """Muse sends get-today's JSON unchanged, plus the changes it has just applied."""
    date: str = Field(..., pattern=r"^\d{4}-\d{2}-\d{2}$")
    tasks: List[TodayTask] = Field(..., max_length=200)
    commitments: List[TodayCommitment] = Field(default_factory=list, max_length=50)
    applied: List[AppliedChange] = Field(default_factory=list, max_length=500)


class TodayChangeRequest(BaseModel):
    clientId: str = Field(..., min_length=8, max_length=64)
    type: Literal["toggle", "move", "add", "commitment"]
    date: str = Field(..., pattern=r"^\d{4}-\d{2}-\d{2}$")
    taskId: Optional[int] = None
    targetClientId: Optional[str] = Field(None, max_length=64)
    done: Optional[bool] = None
    title: Optional[str] = Field(None, max_length=120)
    note: str = Field("", max_length=300)
    timeLabel: str = Field("", max_length=40)
    category: str = Field("Today", max_length=40)
    kind: Optional[str] = Field(None, max_length=60)
