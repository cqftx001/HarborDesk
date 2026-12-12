select s.owner_name,count(*) as pending,
sum(case when n.due_at<=current_timestamp then 1 else 0 end) as overdue
from confirmation c join shipment s on s.id=c.shipment_id join notice n on n.id=c.notice_id
where c.state='PENDING' and n.delivery='SENT' group by s.owner_name order by s.owner_name;
