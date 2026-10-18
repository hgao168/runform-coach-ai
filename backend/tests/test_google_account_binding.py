"""Google identities must not attach to an account solely by email."""

import pytest

from app import main as main_mod
from app.db import get_db_session
from app.db_models import User


class _GoogleResponse:
    def __init__(self, user_info):
        self._user_info = user_info

    def raise_for_status(self):
        pass

    def json(self):
        return self._user_info


class _GoogleClient:
    def __init__(self, user_info):
        self._user_info = user_info

    async def __aenter__(self):
        return self

    async def __aexit__(self, *_args):
        pass

    async def get(self, *_args, **_kwargs):
        return _GoogleResponse(self._user_info)

    async def post(self, *_args, **_kwargs):
        return _GoogleResponse({"id_token": "test-id-token"})


@pytest.mark.anyio
async def test_google_identity_cannot_take_other_linked_account(client, monkeypatch):
    with get_db_session() as session:
        session.add(User(ios_user_id="google_owner", email="owner@example.com", google_sub="owner"))
        session.commit()

    monkeypatch.setattr(main_mod.httpx, "AsyncClient", lambda: _GoogleClient(
        {"email": "owner@example.com", "email_verified": True, "sub": "other"}
    ))
    response = await client.post("/api/v1/auth/google", json={"access_token": "test-token"})
    assert response.status_code in (401, 403, 409)


@pytest.mark.anyio
async def test_google_requires_verified_email(client, monkeypatch):
    monkeypatch.setattr(main_mod.httpx, "AsyncClient", lambda: _GoogleClient(
        {"email": "unverified@example.com", "email_verified": False, "sub": "new"}
    ))
    response = await client.post("/api/v1/auth/google", json={"access_token": "test-token"})
    assert response.status_code == 401


@pytest.mark.anyio
async def test_google_does_not_merge_unverified_password_account(client, monkeypatch):
    with get_db_session() as session:
        session.add(User(ios_user_id="email_unverified", email="shared@example.com", password_hash="stub"))
        session.commit()

    monkeypatch.setattr(main_mod.httpx, "AsyncClient", lambda: _GoogleClient(
        {"email": "shared@example.com", "email_verified": True, "sub": "google-owner"}
    ))
    response = await client.post("/api/v1/auth/google", json={"access_token": "test-token"})
    assert response.status_code == 409


@pytest.mark.anyio
async def test_existing_linked_google_account_still_signs_in(client, monkeypatch):
    with get_db_session() as session:
        session.add(User(ios_user_id="google_owner", email="owner@example.com", google_sub="owner"))
        session.commit()

    monkeypatch.setattr(main_mod.httpx, "AsyncClient", lambda: _GoogleClient(
        {"email": "owner@example.com", "email_verified": True, "sub": "owner"}
    ))
    response = await client.post("/api/v1/auth/google", json={"access_token": "test-token"})
    assert response.status_code == 200, response.text
    assert response.json()["user"]["id"] == "google_owner"


@pytest.mark.anyio
async def test_new_verified_google_account_can_sign_in(client, monkeypatch):
    monkeypatch.setattr(main_mod.httpx, "AsyncClient", lambda: _GoogleClient(
        {"email": "new@example.com", "email_verified": True, "sub": "new-sub"}
    ))
    response = await client.post("/api/v1/auth/google", json={"access_token": "test-token"})
    assert response.status_code == 200, response.text
    assert response.json()["user"]["id"] == "google_new-sub"


@pytest.mark.anyio
async def test_google_callback_rejects_other_audience(client, monkeypatch):
    monkeypatch.setattr(main_mod, "GOOGLE_CLIENT_ID", "our-client")
    monkeypatch.setattr(main_mod, "GOOGLE_CLIENT_SECRET", "test-secret")
    monkeypatch.setattr(main_mod.httpx, "AsyncClient", lambda: _GoogleClient(
        {"email": "owner@example.com", "email_verified": "true", "sub": "owner", "aud": "other-client"}
    ))
    response = await client.post(
        "/api/v1/auth/google/callback", json={"code": "test-code", "redirect_uri": "https://example.com/callback"}
    )
    assert response.status_code == 401


@pytest.mark.anyio
async def test_google_callback_rejects_other_google_subject(client, monkeypatch):
    with get_db_session() as session:
        session.add(User(ios_user_id="google_owner", email="owner@example.com", google_sub="owner"))
        session.commit()

    monkeypatch.setattr(main_mod, "GOOGLE_CLIENT_ID", "our-client")
    monkeypatch.setattr(main_mod, "GOOGLE_CLIENT_SECRET", "test-secret")
    monkeypatch.setattr(main_mod.httpx, "AsyncClient", lambda: _GoogleClient(
        {"email": "owner@example.com", "email_verified": "true", "sub": "other", "aud": "our-client"}
    ))
    response = await client.post(
        "/api/v1/auth/google/callback", json={"code": "test-code", "redirect_uri": "https://example.com/callback"}
    )
    assert response.status_code == 409


@pytest.mark.anyio
async def test_google_callback_accepts_matching_audience_and_subject(client, monkeypatch):
    with get_db_session() as session:
        session.add(User(ios_user_id="google_owner", email="owner@example.com", google_sub="owner"))
        session.commit()

    monkeypatch.setattr(main_mod, "GOOGLE_CLIENT_ID", "our-client")
    monkeypatch.setattr(main_mod, "GOOGLE_CLIENT_SECRET", "test-secret")
    monkeypatch.setattr(main_mod.httpx, "AsyncClient", lambda: _GoogleClient(
        {"email": "owner@example.com", "email_verified": "true", "sub": "owner", "aud": "our-client"}
    ))
    response = await client.post(
        "/api/v1/auth/google/callback", json={"code": "test-code", "redirect_uri": "https://example.com/callback"}
    )
    assert response.status_code == 200, response.text
    assert response.json()["user"]["id"] == "google_owner"


@pytest.mark.anyio
async def test_link_requires_password_session_and_matching_verified_google_identity(client, monkeypatch, auth_headers):
    with get_db_session() as session:
        session.add(User(
            ios_user_id="password_owner",
            email="owner@example.com",
            password_hash=main_mod._hash_password("correct-password"),
        ))
        session.commit()
    monkeypatch.setattr(main_mod, "GOOGLE_IOS_CLIENT_ID", "ios-client")
    monkeypatch.setattr(main_mod.httpx, "AsyncClient", lambda: _GoogleClient(
        {"email": "owner@example.com", "email_verified": True, "sub": "google-sub", "aud": "ios-client"}
    ))
    payload = {"password": "correct-password", "id_token": "valid-token"}
    path = "/api/v1/auth/google/link"
    assert (await client.post(path, json=payload)).status_code == 401
    assert (await client.post(path, headers=auth_headers("password_owner"),
                              json={**payload, "password": "wrong"})).status_code == 401
    response = await client.post(path, headers=auth_headers("password_owner"), json=payload)
    assert response.status_code == 200, response.text
    assert response.json()["user"]["id"] == "password_owner"
    with get_db_session() as session:
        assert session.query(User).filter_by(ios_user_id="password_owner").one().google_sub == "google-sub"
    google_login = await client.post("/api/v1/auth/google", json={"access_token": "google-access"})
    assert google_login.status_code == 200
    assert google_login.json()["user"]["id"] == "password_owner"
    password_login = await client.post(
        "/api/v1/auth/login", json={"email": "owner@example.com", "password": "correct-password"}
    )
    assert password_login.status_code == 200
    assert password_login.json()["user"]["id"] == "password_owner"


@pytest.mark.anyio
@pytest.mark.parametrize("claims", [
    {"email": "owner@example.com", "email_verified": False, "sub": "google-sub", "aud": "ios-client"},
    {"email": "owner@example.com", "email_verified": True, "sub": "google-sub", "aud": "other-client"},
    {"email": "other@example.com", "email_verified": True, "sub": "google-sub", "aud": "ios-client"},
])
async def test_link_rejects_unverified_wrong_audience_or_wrong_email(client, monkeypatch, auth_headers, claims):
    with get_db_session() as session:
        session.add(User(
            ios_user_id="password_owner",
            email="owner@example.com",
            password_hash=main_mod._hash_password("correct-password"),
        ))
        session.commit()
    monkeypatch.setattr(main_mod, "GOOGLE_IOS_CLIENT_ID", "ios-client")
    monkeypatch.setattr(main_mod.httpx, "AsyncClient", lambda: _GoogleClient(claims))
    response = await client.post(
        "/api/v1/auth/google/link", headers=auth_headers("password_owner"),
        json={"password": "correct-password", "id_token": "token"}
    )
    assert response.status_code in (401, 409)
    with get_db_session() as session:
        assert session.query(User).filter_by(ios_user_id="password_owner").one().google_sub is None


@pytest.mark.anyio
async def test_link_rejects_google_subject_owned_by_another_account(client, monkeypatch, auth_headers):
    with get_db_session() as session:
        session.add(User(ios_user_id="google_owner", email="other@example.com", google_sub="google-sub"))
        session.add(User(
            ios_user_id="password_owner", email="owner@example.com",
            password_hash=main_mod._hash_password("correct-password"),
        ))
        session.commit()
    monkeypatch.setattr(main_mod, "GOOGLE_IOS_CLIENT_ID", "ios-client")
    monkeypatch.setattr(main_mod.httpx, "AsyncClient", lambda: _GoogleClient(
        {"email": "owner@example.com", "email_verified": True, "sub": "google-sub", "aud": "ios-client"}
    ))
    response = await client.post(
        "/api/v1/auth/google/link", headers=auth_headers("password_owner"),
        json={"password": "correct-password", "id_token": "token"}
    )
    assert response.status_code == 409


@pytest.mark.anyio
async def test_link_rejects_second_google_subject(client, monkeypatch, auth_headers):
    with get_db_session() as session:
        session.add(User(
            ios_user_id="password_owner", email="owner@example.com",
            password_hash=main_mod._hash_password("correct-password"), google_sub="first-sub",
        ))
        session.commit()
    monkeypatch.setattr(main_mod, "GOOGLE_IOS_CLIENT_ID", "ios-client")
    monkeypatch.setattr(main_mod.httpx, "AsyncClient", lambda: _GoogleClient(
        {"email": "owner@example.com", "email_verified": True, "sub": "second-sub", "aud": "ios-client"}
    ))
    response = await client.post(
        "/api/v1/auth/google/link", headers=auth_headers("password_owner"),
        json={"password": "correct-password", "id_token": "token"}
    )
    assert response.status_code == 409
