-- Defense in depth for INV-D2: the deployment plan of a confirmed plan version never changes.
-- The application enforces this first (status check under the version row lock); this trigger stops
-- any path that bypasses it. Same approach as plan_line_guard in V1. An update is checked against the
-- version before and after the change, so a row can neither enter nor leave a confirmed version.
create function deployment_assignment_guard() returns trigger
language plpgsql as $$
declare
    v_status varchar(10);
begin
    if tg_op in ('UPDATE', 'DELETE') then
        select status into v_status from plan_version where id = old.plan_version_id;
        if v_status = 'CONFIRMED' then
            raise exception 'plan version % is confirmed; its deployment plan cannot be changed', old.plan_version_id
                using errcode = 'check_violation';
        end if;
    end if;

    if tg_op in ('INSERT', 'UPDATE') then
        select status into v_status from plan_version where id = new.plan_version_id;
        if v_status = 'CONFIRMED' then
            raise exception 'plan version % is confirmed; its deployment plan cannot be changed', new.plan_version_id
                using errcode = 'check_violation';
        end if;
    end if;

    if tg_op = 'DELETE' then
        return old;
    end if;
    return new;
end
$$;

create trigger trg_deployment_assignment_guard
    before insert or update or delete on deployment_assignment
    for each row execute function deployment_assignment_guard();
