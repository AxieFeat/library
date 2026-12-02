create table books (
    id bigint generated always as identity primary key,
    title varchar(180) not null check (trim(title) <> ''),
    author varchar(120) not null check (trim(author) <> ''),
    genre varchar(60) not null check (trim(genre) <> ''),
    archived boolean not null default false,
    version bigint not null default 0
);
create index books_selection on books (archived, lower(title), id);
create index books_genre on books (lower(genre));
