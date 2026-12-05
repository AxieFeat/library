-- Keep historic loans and inventory identifiers when a copy is removed.
alter table copies add column archived boolean not null default false;
