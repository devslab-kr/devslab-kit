-- When the account's password was last changed or reset. A bearer token issued before this
-- instant is rejected, so a password change or an administrator reset ends existing sessions.
-- NULL (the value for every existing row) means "never changed": tokens stay valid until
-- they expire or the account is deleted, locked or disabled.
ALTER TABLE platform_user_account
    ADD COLUMN IF NOT EXISTS credentials_changed_at timestamp with time zone;
