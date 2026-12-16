from uuid import uuid4

import pytest

from app.db import get_db_session
from app.db_models import User


@pytest.mark.anyio
async def test_history_and_plans_round_trip_with_account_isolation(client, test_user, auth_headers):
    ios = auth_headers(test_user)
    android = auth_headers(test_user)
    with get_db_session() as session:
        session.add(User(ios_user_id="other-account"))
        session.commit()
    other = auth_headers("other-account")
    record_id = str(uuid4())
    path = f"/account-records/plan/{record_id}"
    create = {
        "expected_revision": 0,
        "created_at": 1_767_000_000_000,
        "fields": {"plan": {"summary": "Easy week"}, "workout_logs": {"Mon": "Done"}},
    }
    assert (await client.get("/account-records/plan")).status_code == 401
    first = await client.put(path, headers=ios, json=create)
    assert first.status_code == 200 and first.json()["revision"] == 1
    assert (await client.put(path, headers=ios, json=create)).json() == first.json()
    from_android = await client.get("/account-records/plan", headers=android)
    assert from_android.json()["records"] == [first.json()]
    assert (await client.get("/account-records/plan", headers=other)).json()["records"] == []
    disjoint = {
        **create,
        "expected_revision": 1,
        "fields": {"plan": {"summary": "Recovery week"}},
    }
    updated = (await client.put(path, headers=android, json=disjoint)).json()
    assert updated["revision"] == 2
    assert updated["fields"]["workout_logs"] == {"Mon": "Done"}
    stale = {**disjoint, "fields": {"plan": {"summary": "Stale week"}}}
    assert (await client.put(path, headers=ios, json=stale)).status_code == 409
    delete = {**create, "expected_revision": 2, "fields": None, "delete": True}
    assert (await client.put(path, headers=ios, json=delete)).json()["fields"] is None
    assert (await client.put(path, headers=android, json=create)).status_code == 409
    assert (await client.get("/account-records/plan", headers=android)).json()["records"] == [
        {**updated, "revision": 3, "fields": None},
    ]
    history = {
        **create,
        "fields": {"result": {"summary": "History result"}, "video_filename": "clip.mp4"},
    }
    history_path = f"/account-records/history/{record_id}"
    assert (await client.put(history_path, headers=android, json=history)).status_code == 200
    history_page = (await client.get("/account-records/history", headers=ios)).json()
    assert history_page["records"][0]["fields"] == history["fields"]


@pytest.mark.anyio
async def test_active_plan_can_change_after_explicit_clear(client, test_user, auth_headers):
    headers = auth_headers(test_user)
    path = "/account-records/active-plan/current"
    change = {"expected_revision": 0, "created_at": 1, "fields": {"plan_id": str(uuid4())}}
    assert (await client.put(path, headers=headers, json=change)).status_code == 200
    cleared = {**change, "expected_revision": 1, "fields": None, "delete": True}
    assert (await client.put(path, headers=headers, json=cleared)).status_code == 200
    assert (await client.put(path, headers=headers, json=change)).status_code == 409
    next_plan = {**change, "expected_revision": 2, "fields": {"plan_id": str(uuid4())}}
    current = (await client.put(path, headers=headers, json=next_plan)).json()
    assert current["fields"] == next_plan["fields"] and current["revision"] == 3
