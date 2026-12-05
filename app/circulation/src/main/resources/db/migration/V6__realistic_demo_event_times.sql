-- Retime historical synthetic circulation only. Actual issues/returns are preserved.
-- A seeded issue uses ticket "ЧБ-<reader id>"; the live API uses the numeric id.
create temporary table demo_time_scope (marker integer) on commit drop;
create function pg_temp.demo_event_time(event_day date, event_key text, is_return boolean)
returns timestamptz language sql stable strict as $$
    with samples as (
        select (hashtextextended(event_key || ':first', 0) & 2147483647)::double precision / 2147483648 as u,
               (hashtextextended(event_key || ':second', 0) & 2147483647)::double precision / 2147483648 as v
    ), hours as (
        select case when extract(isodow from event_day) >= 6 then 36000 else 32400 end as opens,
               least(case when extract(isodow from event_day) >= 6 then 61200 else 68400 end,
                     case when event_day = current_date then extract(epoch from localtime) else 86400 end) as closes
    ), bounds as (
        select case when closes > opens then opens else greatest(0, closes - 3600) end as opens,
               closes from hours
    )
    select (event_day::timestamp + make_interval(secs =>
        floor(opens + greatest(0, closes - opens) *
            (case when is_return then 0.30 * u + 0.70 * v else 0.65 * u + 0.35 * v end))
        )) at time zone current_setting('TimeZone')
    from samples cross join bounds
$$;

with demo as (
    select l.id, l.issued_on, l.returned_on, l.returned_at,
           pg_temp.demo_event_time(l.issued_on, l.id || ':issued', false) as new_issue,
           pg_temp.demo_event_time(l.returned_on, l.id || ':returned', true) as new_return,
           -- The former seed and V5 used two deterministic time formulas. A live
           -- return has its actual timestamp and must not be overwritten.
           (l.returned_on is not null and (l.returned_at is null
             or l.returned_at = (l.returned_on + make_interval(hours => 19 + (l.id % 4)::int,
                 mins => (l.id % 60)::int)) at time zone current_setting('TimeZone')
             or l.returned_at = (l.returned_on + make_interval(hours => 19 + (l.copy_id % 4)::int,
                 mins => (l.copy_id % 60)::int)) at time zone current_setting('TimeZone'))) as synthetic_return
    from loans l
    join copies c on c.id = l.copy_id
    join readers r on r.id = l.reader_id
    where c.inventory like 'DEMO-LIB-%'
      and l.ticket = 'ЧБ-' || r.id
      and r.passport_series = '0000'
      and r.passport_number between '700001' and '700240'
), adjusted as (
    select *,
           case when returned_at is not null and not synthetic_return and returned_on = issued_on
                then least(new_issue, greatest(
                    issued_on::timestamp at time zone current_setting('TimeZone'),
                    returned_at - interval '1 minute')) else new_issue end as issue_time
    from demo
)
update loans l
set issued_at = a.issue_time,
    returned_at = case
        when a.returned_on is null then null
        when not a.synthetic_return then a.returned_at
        when a.returned_on = a.issued_on then greatest(a.issue_time,
            least(greatest(a.new_return, a.issue_time + interval '5 minutes'),
                  (a.returned_on + time '23:59:59') at time zone current_setting('TimeZone'),
                  now()))
        else a.new_return
    end
from adjusted a
where l.id = a.id;

drop function pg_temp.demo_event_time(date, text, boolean);
