create table shipment (
  id varchar(100) primary key, container varchar(32) not null, customer varchar(120) not null,
  recipient varchar(254) not null, owner_name varchar(64) not null, terminal varchar(12) not null,
  eta date, lookup_state varchar(30) not null, receipt_date date, revision int not null default 0,
  change_note varchar(800), created_by varchar(64) not null, created_at timestamp with time zone default current_timestamp
);
create table notice (
  id varchar(36) primary key, customer varchar(120) not null, recipient varchar(254) not null,
  body text not null, delivery varchar(24) not null, created_at timestamp with time zone default current_timestamp,
  sent_at timestamp with time zone, due_at timestamp with time zone
);
create table confirmation (
  id varchar(36) primary key, notice_id varchar(36) references notice, shipment_id varchar(100) references shipment,
  revision int not null, terminal varchar(12) not null, eta date not null, receipt_date date not null,
  state varchar(24) not null, evidence text, unique(shipment_id,revision)
);
create table task (
  id varchar(36) primary key, confirmation_id varchar(36) not null references confirmation,
  kind varchar(24) not null, owner_name varchar(64) not null, note text not null, is_open boolean not null,
  unique(confirmation_id,kind)
);
create table reply (
  message_id varchar(240) primary key, notice_id varchar(36) not null references notice,
  body text not null, decision text not null, created_at timestamp with time zone default current_timestamp
);
create index confirmation_notice on confirmation(notice_id);
create index notice_due on notice(delivery,due_at);
create index shipment_customer on shipment(customer,owner_name);
