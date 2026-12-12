select s.*,c.state as confirmation_state,c.id as confirmation_id from shipment s
left join confirmation c on c.shipment_id=s.id and c.state!='SUPERSEDED'
where s.id in (select shipment_id from confirmation where state='PENDING'
union select id from shipment where receipt_date is null union select id from shipment where change_note is not null)
order by s.created_at desc,s.id desc limit 1000;
