\set i random(0, 1999)
select s.*,c.state as confirmation_state,c.id as confirmation_id from shipment s
left join confirmation c on c.shipment_id=s.id and c.state!='SUPERSEDED'
where s.customer='Cust' || :i and s.created_at>='2025-03-01' and s.created_at<'2025-04-01' order by s.created_at desc,s.id desc limit 21;
