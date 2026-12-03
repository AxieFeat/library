create index loans_issued_date on loans(issued_on);
create index loans_returned_date on loans(returned_on) where returned_on is not null;
create index loans_open_due_date on loans(due_on) where returned_on is null;
