-- When the broker confirmed the send message; the scan republishes only what was never confirmed
-- or has waited far too long.
alter table notice add column published_at timestamp with time zone;
