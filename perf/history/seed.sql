-- A long history with a realistic amount of open work: 1,000,000 containers, 200 waiting for the
-- customer and 50 just imported. 250,000 notices with one reply each, 200,000 handoffs, 2,000 customers.
-- Row i was created at 2023-06-01 + i * 95 seconds, so queries can compute any position.
truncate task, reply_suggestion, reply, confirmation, handoff, notice, shipment cascade;

insert into shipment(id, container, customer, recipient, owner_name, terminal, eta, lookup_state, receipt_date, revision, created_by, created_at)
select 'S' || i, 'HDKU' || lpad(i::text, 7, '0'), 'Cust' || (((i - 1) / 4 + 1) % 2000),
       'c' || (((i - 1) / 4 + 1) % 2000) || '@example.invalid', 'op' || (i % 50), 'W182', ts::date + 3, 'FOUND',
       case when i <= 999950 then ts::date + 5 end, 1, 'seed', ts
from (select i, timestamp with time zone '2023-06-01' + i * interval '95 seconds' ts from generate_series(1, 1000000) i) x;

insert into notice(id, customer, recipient, body, delivery, created_at, sent_at, due_at)
select 'N' || n, 'Cust' || (n % 2000), 'c' || (n % 2000) || '@example.invalid', 'demo notice', 'SENT', ts, ts, ts + interval '1 day'
from (select n, timestamp with time zone '2023-06-01' + n * interval '380 seconds' ts from generate_series(1, 250000) n) x;

-- Without statistics the foreign-key checks below may scan whole tables.
analyze shipment, notice;

insert into confirmation(id, notice_id, shipment_id, revision, terminal, eta, receipt_date, state, evidence)
select 'C' || substr(id, 2), 'N' || ((substr(id, 2)::int - 1) / 4 + 1), id, 1, terminal, eta, receipt_date,
       case when substr(id, 2)::int > 999750 then 'PENDING' else 'CONFIRMED' end, 'seed'
from shipment where receipt_date is not null;

insert into reply(message_id, notice_id, body, decision, created_at)
select 'M' || n, 'N' || n, repeat('seed reply ', 20), '[]', now() from generate_series(1, 250000) n;
insert into handoff(id, shipment_id, author, owner_name, note, created_at)
select 'H' || n, 'S' || (n * 5), 'op1', 'op2', 'seed handoff', now() from generate_series(1, 200000) n;

vacuum analyze;
select (select count(*) from shipment) shipments, (select count(*) from confirmation where state = 'PENDING') pending,
       (select count(*) from reply) replies, (select count(*) from handoff) handoffs;
