\set i random(0, 1999)
select s.*,c.state as confirmation_state,c.id as confirmation_id from shipment s
left join confirmation c on c.shipment_id=s.id and c.state!='SUPERSEDED'
where s.customer='Cust' || :i order by s.created_at desc,s.id desc limit 21;
