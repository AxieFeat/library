create table copies (
    id bigint generated always as identity primary key,
    book_id bigint not null check (book_id > 0),
    inventory varchar(32) not null unique check (trim(inventory) <> '')
);
create index copies_book on copies(book_id);
create table loans (
    id bigint generated always as identity primary key,
    copy_id bigint not null references copies(id),
    ticket varchar(32) not null check (trim(ticket) <> ''),
    issued_on date not null default current_date,
    due_on date not null check (due_on >= issued_on),
    returned_on date check (returned_on >= issued_on)
);
create unique index loans_one_open on loans(copy_id) where returned_on is null;
create index loans_copy_history on loans(copy_id,id desc);
