create table handoff(id varchar(36) primary key,shipment_id varchar(100) not null references shipment,
    author varchar(64) not null,owner_name varchar(64) not null,note varchar(800) not null,created_at timestamp with time zone default current_timestamp);
