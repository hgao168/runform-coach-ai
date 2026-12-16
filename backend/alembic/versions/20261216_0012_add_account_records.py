"""Add account-owned history and plan records.

Revision ID: 20261216_0012
Revises: 20261214_0011
"""

import sqlalchemy as sa

from alembic import op

revision = "20261216_0012"
down_revision = "20261214_0011"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "account_records",
        sa.Column("user_id", sa.Integer(), sa.ForeignKey("users.id", ondelete="CASCADE")),
        sa.Column("collection", sa.String(16), nullable=False),
        sa.Column("record_id", sa.String(36), nullable=False),
        sa.Column("revision", sa.Integer(), nullable=False),
        sa.Column("created_at", sa.BigInteger(), nullable=False),
        sa.Column("fields", sa.JSON(), nullable=True),
        sa.PrimaryKeyConstraint("user_id", "collection", "record_id"),
    )


def downgrade() -> None:
    op.drop_table("account_records")
