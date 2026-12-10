\set o random(0, 49)
select t.*,c.shipment_id,s.container from task t join confirmation c on c.id=t.confirmation_id
join shipment s on s.id=c.shipment_id
where t.is_open and t.owner_name=('op' || :o::text) order by t.kind,s.id;
