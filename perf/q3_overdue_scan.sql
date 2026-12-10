select distinct n.id from notice n join confirmation c on c.notice_id=n.id
where n.delivery='SENT' and n.due_at<=current_timestamp and c.state='PENDING'
and not exists(select 1 from task t where t.kind='OVERDUE' and t.confirmation_id=c.id) limit 100;
