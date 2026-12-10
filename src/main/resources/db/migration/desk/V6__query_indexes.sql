-- Hot queries filter on a small "live" slice of large history tables.
-- Operator to-do list: open tasks of one owner.
create index task_owner_open on task(owner_name, is_open, kind);
-- Manager backlog and overdue scan: confirmations still PENDING.
create index confirmation_state_notice on confirmation(state, notice_id);
