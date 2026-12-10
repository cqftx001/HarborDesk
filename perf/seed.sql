-- Synthetic history for query benchmarks: 1,000,000 containers in 250,000 notices, 50 operators.
-- Containers 1..980,000 are history (90% CONFIRMED, 10% SUPERSEDED); 980,001..1,000,000 are PENDING.
-- Pending 980,001..990,000 are past due; 989,601..990,000 still have no OVERDUE task (what the scan finds).
truncate task, reply, confirmation, handoff, notice, shipment cascade;

insert into notice(id, customer, recipient, body, delivery, created_at, sent_at, due_at)
select 'N' || n, 'Cust' || (n % 2000), 'c' || (n % 2000) || '@example.invalid', 'demo notice', 'SENT',
       ts, ts, case when n <= 247500 then ts + interval '1 day' else now() + interval '1 day' end
from (select n, timestamp with time zone '2024-01-01' + (n * interval '4 minutes') as ts
      from generate_series(1, 250000) n) x;
update notice set created_at = now() - interval '2 days', sent_at = now() - interval '2 days',
                  due_at = now() - interval '1 day' where id in (select 'N' || n from generate_series(245001, 247500) n);

insert into shipment(id, container, customer, recipient, owner_name, terminal, eta, lookup_state, receipt_date, revision, created_by)
select 'S' || i, 'HDKU' || lpad(i::text, 7, '0'), 'Cust' || (((i - 1) / 4 + 1) % 2000),
       'c' || (((i - 1) / 4 + 1) % 2000) || '@example.invalid', 'op' || (i % 50), 'W182',
       date '2024-01-03' + (i / 2000), 'FOUND', date '2024-01-05' + (i / 2000), 1, 'seed'
from generate_series(1, 1000000) i;

insert into confirmation(id, notice_id, shipment_id, revision, terminal, eta, receipt_date, state, evidence)
select 'C' || i, 'N' || ((i - 1) / 4 + 1), 'S' || i, 1, 'W182', date '2024-01-03' + (i / 2000),
       date '2024-01-05' + (i / 2000),
       case when i > 980000 then 'PENDING' when i % 10 = 0 then 'SUPERSEDED' else 'CONFIRMED' end,
       case when i <= 980000 then 'seed' end
from generate_series(1, 1000000) i;

-- Closed historical tasks on 30% of history, open OVERDUE on past-due pending, open REVIEW on some others.
insert into task(id, confirmation_id, kind, owner_name, note, is_open)
select 'T' || i, 'C' || i, case when i % 2 = 0 then 'OVERDUE' else 'REVIEW' end, 'op' || (i % 50), 'seed', false
from generate_series(1, 980000) i where i % 10 < 3;
insert into task(id, confirmation_id, kind, owner_name, note, is_open)
select 'T' || i, 'C' || i, 'OVERDUE', 'op' || (i % 50), 'seed', true from generate_series(980001, 989600) i;
insert into task(id, confirmation_id, kind, owner_name, note, is_open)
select 'T' || i, 'C' || i, 'REVIEW', 'op' || (i % 50), 'seed', true from generate_series(990001, 992000) i;

vacuum analyze;
select (select count(*) from shipment) shipments, (select count(*) from notice) notices,
       (select count(*) from confirmation) confirmations, (select count(*) from task) tasks,
       (select count(*) from task where is_open) open_tasks,
       (select count(*) from confirmation where state = 'PENDING') pending;
