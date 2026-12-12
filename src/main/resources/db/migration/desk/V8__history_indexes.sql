-- Shipment detail: foreign keys get no index of their own in PostgreSQL.
create index reply_notice on reply(notice_id);
create index handoff_shipment on handoff(shipment_id);
-- History: newest first with keyset paging, or one container number.
create index shipment_created on shipment(created_at, id);
create index shipment_container on shipment(container);
-- Unfinished list: never planned (receipt_date is null) or waiting for a new plan (change_note).
create index shipment_receipt_date on shipment(receipt_date);
create index shipment_change_note on shipment(change_note);
