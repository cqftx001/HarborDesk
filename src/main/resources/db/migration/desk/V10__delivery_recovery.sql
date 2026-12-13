-- A mail that certainly never left is tried again by the program, a few times and later each time.
alter table notice add column send_attempts int not null default 0;
alter table notice add column retry_at timestamp with time zone;
alter table notice add column send_error varchar(300);
-- Who checked a mail whose result was unknown, and on what grounds.
alter table notice add column checked_by varchar(64);
alter table notice add column check_note varchar(500);
alter table notice add column checked_at timestamp with time zone;
