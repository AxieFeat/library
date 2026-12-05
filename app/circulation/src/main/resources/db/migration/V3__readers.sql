create table readers (
    id bigint generated always as identity primary key,
    full_name varchar(180) not null check (trim(full_name) <> ''),
    birth_date date not null,
    passport_series varchar(4) not null check (passport_series ~ '^[0-9]{4}$'),
    passport_number varchar(6) not null check (passport_number ~ '^[0-9]{6}$'),
    phone varchar(12) not null check (phone ~ '^\+7[0-9]{10}$'),
    registered_on date not null default current_date,
    unique (passport_series, passport_number)
);

create index readers_name on readers(lower(full_name), id);
alter table loans add column reader_id bigint references readers(id);
create index loans_reader_history on loans(reader_id, id desc);
