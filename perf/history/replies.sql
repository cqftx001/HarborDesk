\set i random(1, 999000)
select r.message_id,r.body,r.created_at from reply r join confirmation c on c.notice_id=r.notice_id
where c.shipment_id='S' || :i order by r.created_at desc;
