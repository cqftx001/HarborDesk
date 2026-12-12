\set i random(1, 999000)
select s.*,c.state as confirmation_state,c.id as confirmation_id from shipment s
left join confirmation c on c.shipment_id=s.id and c.state!='SUPERSEDED'
where s.container='HDKU' || lpad(:i::text, 7, '0') order by s.created_at desc,s.id desc limit 21;
