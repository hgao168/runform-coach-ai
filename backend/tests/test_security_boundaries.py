"""Regression tests for signed account identity and upload ownership boundaries."""

import pytest

from app import main as main_mod
from app.db import get_db_session
from app.db_models import User


@pytest.fixture(autouse=True)
def configured_test_secret(monkeypatch):
    monkeypatch.setattr(main_mod, "AUTH_TOKEN_SECRET", "test-only-signing-secret-with-at-least-32-bytes")


def _headers(user_id: str) -> dict[str, str]:
    return {"Authorization": f"Bearer {main_mod._make_access_token(user_id)}"}


@pytest.mark.anyio
async def test_profile_rejects_missing_forged_and_other_account_tokens(client, test_user):
    with get_db_session() as session:
        session.add(User(ios_user_id="second-account"))
        session.commit()

    payload = {"ios_user_id": test_user, "nickname": "private"}
    assert (await client.put("/profile", json=payload)).status_code == 401
    assert (
        await client.put(
            "/profile", json=payload, headers={"Authorization": f"Bearer movenova_{test_user}"}
        )
    ).status_code == 401
    assert (await client.put("/profile", json=payload, headers=_headers("second-account"))).status_code == 403
    response = await client.put("/profile", json=payload, headers=_headers(test_user))
    assert response.status_code == 200, response.text


@pytest.mark.anyio
async def test_profile_cannot_change_account_email(client, test_user):
    response = await client.put(
        "/profile",
        json={"ios_user_id": test_user, "email": "attacker@example.com"},
        headers=_headers(test_user),
    )
    assert response.status_code == 403


@pytest.mark.anyio
async def test_session_and_strava_mutations_reject_other_account(client, test_user):
    with get_db_session() as session:
        session.add(User(ios_user_id="second-account"))
        session.commit()

    other = _headers("second-account")
    sessions = await client.get(f"/api/v1/sessions?ios_user_id={test_user}", headers=other)
    disconnect = await client.post(
        "/integrations/strava/disconnect",
        json={"ios_user_id": test_user},
        headers=other,
    )
    assert sessions.status_code == 403
    assert disconnect.status_code == 403


def test_signed_tokens_reject_tampering_expiry_and_legacy_format(monkeypatch):
    token = main_mod._make_access_token("test-user-001")
    assert main_mod._verify_access_token(f"Bearer {token}") == "test-user-001"
    with pytest.raises(main_mod.HTTPException) as tampered:
        main_mod._verify_access_token(f"Bearer {token[:-1]}A")
    assert tampered.value.status_code == 401

    monkeypatch.setattr(main_mod, "AUTH_TOKEN_TTL_SECONDS", -1)
    expired = main_mod._make_access_token("test-user-001")
    with pytest.raises(main_mod.HTTPException) as rejected:
        main_mod._verify_access_token(f"Bearer {expired}")
    assert rejected.value.status_code == 401

    with pytest.raises(main_mod.HTTPException) as legacy:
        main_mod._verify_access_token("Bearer movenova_test-user-001")
    assert legacy.value.status_code == 401

    with pytest.raises(main_mod.HTTPException) as malformed:
        main_mod._verify_access_token("Bearer rf1.invalid.!")
    assert malformed.value.status_code == 401
