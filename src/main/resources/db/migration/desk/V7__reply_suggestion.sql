-- What the model read from a reply for one container, kept for an operator to accept or dismiss.
create table reply_suggestion (
  id varchar(36) primary key,
  confirmation_id varchar(36) not null references confirmation,
  message_id varchar(240) not null,
  verdict varchar(24),
  proposed_date date,
  reason varchar(200),
  quote text not null,
  status varchar(16) not null,
  created_at timestamp with time zone default current_timestamp,
  unique(confirmation_id, message_id)
);
create index reply_suggestion_open on reply_suggestion(status, confirmation_id);
