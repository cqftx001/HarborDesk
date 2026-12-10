create table import_batch(id varchar(100) primary key, operator_name varchar(64) not null, created_at timestamp with time zone default current_timestamp);
create table import_line(batch_id varchar(100) references import_batch, shipment_id varchar(100), payload text not null, result varchar(32) not null, detail varchar(500), primary key(batch_id,shipment_id));
