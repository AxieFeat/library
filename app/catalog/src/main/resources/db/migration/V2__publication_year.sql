alter table books add column publication_year integer
    check (publication_year between 1 and 9999);
