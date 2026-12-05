-- Historical rows have only a date. Keep the time null rather than inventing it.
alter table loans add column issued_at timestamptz;
alter table loans add column returned_at timestamptz;
alter table loans alter column issued_at set default now();
-- Only the explicitly generated demo inventory has synthetic historical times.
-- Real legacy operations stay null.
update loans l
set issued_at = (l.issued_on + make_interval(hours => 8 + (l.id % 10)::int,
                                             mins => (l.id % 60)::int)) at time zone current_setting('TimeZone'),
    returned_at = case when l.returned_on is not null then
        (l.returned_on + make_interval(hours => 19 + (l.id % 4)::int,
                                       mins => (l.id % 60)::int)) at time zone current_setting('TimeZone')
    end
from copies c
where c.id = l.copy_id and c.inventory like 'DEMO-LIB-%';
create index loans_issued_at on loans(issued_at) where issued_at is not null;
create index loans_returned_at on loans(returned_at) where returned_at is not null;
