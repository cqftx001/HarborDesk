\set i random(90000, 110000)
select s.*,c.state as confirmation_state,c.id as confirmation_id from shipment s
left join confirmation c on c.shipment_id=s.id and c.state!='SUPERSEDED'
where (s.created_at,s.id)<(timestamp with time zone '2023-06-01' + :i * interval '95 seconds','S' || :i)
order by s.created_at desc,s.id desc limit 21;
