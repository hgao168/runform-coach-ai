"""Account-owned saved plan and analysis records shared by the mobile apps."""

import json
from typing import Annotated, Any, Literal
from uuid import UUID

from fastapi import APIRouter, Depends, HTTPException, Query
from pydantic import BaseModel, Field, model_validator
from sqlalchemy import select

from .db import get_db_session
from .db_models import AccountRecord, User

Collection = Literal["history", "plan", "active-plan", "manual-plan"]
MAX_RECORD_BYTES = 256 * 1024
PAGE_SIZE = 25


class RecordVersion(BaseModel):
    record_id: str
    revision: int
    created_at: int
    fields: dict[str, Any] | None


class RecordChange(BaseModel):
    expected_revision: int = Field(ge=0)
    created_at: int = Field(ge=0, le=253_402_300_799_999)
    fields: dict[str, Any] | None = None
    delete: bool = False

    @model_validator(mode="after")
    def require_payload_or_delete(self):
        if self.delete == (self.fields is not None):
            raise ValueError("Provide either record fields or an explicit deletion.")
        return self


class RecordPage(BaseModel):
    records: list[RecordVersion]
    next_after: str | None


def _version(record: AccountRecord) -> RecordVersion:
    return RecordVersion(
        record_id=record.record_id,
        revision=record.revision,
        created_at=record.created_at,
        fields=record.fields,
    )


def _record_id(collection: Collection, value: str) -> str:
    if collection in ("active-plan", "manual-plan"):
        if value == "current":
            return value
    else:
        try:
            return str(UUID(value))
        except ValueError:
            pass
    raise HTTPException(422, "Invalid record ID.")


def router_for(require_principal) -> APIRouter:
    router = APIRouter(prefix="/account-records", tags=["account records"])

    @router.get("/{collection}", response_model=RecordPage)
    def list_records(
        collection: Collection,
        principal: Annotated[str, Depends(require_principal)],
        after: Annotated[str | None, Query(max_length=36)] = None,
    ) -> RecordPage:
        statement = (
            select(AccountRecord)
            .join(User, User.id == AccountRecord.user_id)
            .where(User.ios_user_id == principal, AccountRecord.collection == collection)
        )
        if after is not None:
            statement = statement.where(AccountRecord.record_id > _record_id(collection, after))
        statement = statement.order_by(AccountRecord.record_id).limit(PAGE_SIZE + 1)
        with get_db_session() as session:
            records = [_version(row) for row in session.scalars(statement)]
        page = records[:PAGE_SIZE]
        next_after = page[-1].record_id if len(records) > PAGE_SIZE else None
        return RecordPage(records=page, next_after=next_after)

    @router.put("/{collection}/{record_id}", response_model=RecordVersion)
    def write_record(
        collection: Collection,
        record_id: str,
        change: RecordChange,
        principal: Annotated[str, Depends(require_principal)],
    ) -> RecordVersion:
        record_id = _record_id(collection, record_id)
        with get_db_session() as session:
            # Serialize changes for this owner, including concurrent first inserts.
            owner = session.scalar(
                select(User.id).where(User.ios_user_id == principal).with_for_update(),
            )
            if owner is None:
                raise HTTPException(404, "Account no longer exists.")
            record = session.get(AccountRecord, (owner, collection, record_id))
            immutable_tombstone = collection in ("history", "plan")
            if (
                record and record.fields is None and immutable_tombstone and not change.delete
            ):
                raise HTTPException(409, "This record was deleted.")
            if change.delete:
                fields = None
            else:
                previous = record.fields if record else None
                fields = {**(previous or {}), **(change.fields or {})}
                try:
                    size = len(json.dumps(fields, allow_nan=False).encode("utf-8"))
                except (ValueError, RecursionError):
                    raise HTTPException(422, "Invalid record data.") from None
                if size > MAX_RECORD_BYTES:
                    raise HTTPException(413, "Record is too large.")
            if record and fields == record.fields:
                return _version(record)
            revision = record.revision if record else 0
            if revision != change.expected_revision:
                raise HTTPException(409, "This record changed on another device.")
            if record is None:
                record = AccountRecord(
                    user_id=owner,
                    collection=collection,
                    record_id=record_id,
                    revision=1,
                    created_at=change.created_at,
                    fields=fields,
                )
                session.add(record)
            else:
                record.revision += 1
                record.fields = fields
                if not immutable_tombstone:
                    record.created_at = change.created_at
            result = _version(record)
            session.commit()
            return result

    return router
