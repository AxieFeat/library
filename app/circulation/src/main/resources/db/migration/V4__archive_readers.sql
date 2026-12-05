alter table readers add column archived boolean not null default false;
create index readers_active_name on readers(lower(full_name), id) where not archived;
