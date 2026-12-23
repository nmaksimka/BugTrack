alter table fix_attempts alter column reviewer_id drop not null;
alter table fix_attempts add column version bigint not null default 0;
