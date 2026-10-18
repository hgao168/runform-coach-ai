# RunForm backend accuracy update

Preferred endpoint: `POST /analyze-metrics`.

iOS now extracts Apple Vision pose metrics locally and sends only JSON metrics to the backend. The backend returns:

- video quality score and reasons
- no misleading `0 spm` cadence display
- cadence marked `Not measurable` when ankle visibility is poor
- targeted strength/run drill recommendations

Deploy to Railway after copying `backend/app/*.py` and `backend/requirements.txt`.

## Staging security configuration

Before deploying this revision to **staging**, set `AUTH_TOKEN_SECRET` to a
staging-specific random secret of at least 32 characters. Authentication fails
closed with HTTP 503 if it is absent or too short; `GET /health` reports
`auth: "not_configured"` and `status: "degraded"`. Previously issued
`movenova_<user-id>` tokens are not accepted, so existing clients must sign in
again after the staging update. Do not copy a production signing secret into
staging or deploy this revision to production as part of staging validation.

If the scheduled challenge notification job is used, configure a separate
`CHALLENGE_NOTIFY_SECRET` (at least 32 characters) in the staging service and
send it as `X-Service-Key`. `MAX_ANALYZE_VIDEO_BYTES` optionally adjusts the
raw-video upload cap (default 100 MiB); an upload beyond the cap returns HTTP
413.

To enable iOS Google account linking in staging, set `GOOGLE_IOS_CLIENT_ID`
to the iOS OAuth client ID embedded in the staging app. The server checks
Google ID-token audience against this value (or `GOOGLE_CLIENT_ID` for web
clients); if neither is configured, linking fails closed with HTTP 503.
An existing password account can link only after a valid signed session,
current password recheck, and a verified Google ID token whose email matches
the account. Google sign-in with an unlinked password email returns HTTP 409
and the user must link from Profile first. Do not change production configuration
as part of staging validation.

The iOS Debug build sends Strava requests to staging, not production. Before
testing Strava connect/sync there, configure the staging Strava OAuth client,
redirect URL, and callback to land on staging; otherwise those features may
remain unavailable in staging. The iOS Release build and production settings
are unchanged.

## Postgres setup (Phase 1)

Set `DATABASE_URL` on Railway for the backend service.

- Railway usually provides a Postgres connection URL.
- Backend health endpoint now validates DB connectivity when configured:
	- `GET /health` returns `db.status = "ok"` when connection succeeds.
	- If `DATABASE_URL` is missing, `db.status = "not_configured"`.

Example expected health payload:

```json
{
	"status": "ok",
	"service": "runform-coach-ai",
	"version": "0.5.0",
	"environment": "production",
	"db": {
		"configured": true,
		"status": "ok"
	}
}
```

## SQLAlchemy + Alembic (Phase 2)

This repo now includes SQLAlchemy models for Strava integration tables and Alembic migration scaffolding.

### Tables added

- `users`
- `oauth_connections`
- `strava_runs`
- `strava_weekly_stats`

### Run migrations

From `backend/`:

```powershell
set DATABASE_URL=postgresql://<user>:<password>@<host>:<port>/<db>
alembic upgrade head
```

Create a new migration later:

```powershell
alembic revision -m "describe_change"
alembic upgrade head
```

## Strava OAuth endpoints (Phase 3)

Required environment variables:

- `DATABASE_URL`
- `STRAVA_CLIENT_ID`
- `STRAVA_CLIENT_SECRET`
- `STRAVA_REDIRECT_URI` (must match Strava app settings)
- `STRAVA_TOKEN_ENCRYPTION_KEY` (Fernet key)

Optional environment variables:

- `STRAVA_SCOPES` (default: `read,activity:read_all`)
- `STRAVA_STATE_SECRET` (defaults to `STRAVA_CLIENT_SECRET`)
- `STRAVA_APP_CALLBACK_URL` (if set, callback redirects to app URL)

Endpoints:

- `GET /integrations/strava/connect?ios_user_id=<id>`
- `GET /integrations/strava/callback?code=...&state=...`
- `GET /integrations/strava/status?ios_user_id=<id>`
- `POST /integrations/strava/disconnect` with body `{ "ios_user_id": "..." }`

Generate a Fernet key example:

```powershell
python -c "from cryptography.fernet import Fernet; print(Fernet.generate_key().decode())"
```

## Email verification mail provider (HTTP API)

Email verification uses Resend HTTP API (no SMTP required).

Required environment variables:

- `RESEND_API_KEY`
- `RESEND_FROM_EMAIL` (for example: `RunForm <noreply@movenova.ai>`)
- one of:
	- `EMAIL_VERIFICATION_URL_BASE` (full verify endpoint URL, e.g. `https://<domain>/api/v1/auth/verify-email`)
	- `PUBLIC_BASE_URL` (service base URL; backend appends `/api/v1/auth/verify-email`)
	- `RAILWAY_PUBLIC_DOMAIN` (fallback)

Optional:

- `RESEND_API_URL` (defaults to `https://api.resend.com/emails`)
- `EMAIL_VERIFICATION_TOKEN_TTL_MINUTES` (default `1440`)

## Password reset mail flow

The backend now supports password reset via email link:

- `POST /api/v1/auth/forgot-password`
- `POST /api/v1/auth/reset-password`

Required environment variables:

- `RESEND_API_KEY`
- `RESEND_FROM_EMAIL`
- one of:
	- `RESET_PASSWORD_URL_BASE` (full reset page URL, e.g. `https://app.movenova.ai/reset-password`)
	- `PUBLIC_BASE_URL` (backend appends `/reset-password`)
	- `RAILWAY_PUBLIC_DOMAIN` (fallback appends `/reset-password`)

Recommended:

- `RESET_PASSWORD_TOKEN_SECRET` (strong random secret for signing reset tokens)

Optional:

- `RESET_PASSWORD_TOKEN_TTL_MINUTES` (default `30`)
- `RESEND_API_URL` (defaults to `https://api.resend.com/emails`)
