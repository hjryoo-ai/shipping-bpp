-- INV-P1: the V1 plan_line_guard checked only the version after an update, so moving a line out of a
-- confirmed version (update plan_line set plan_version_id = <draft> ...) passed. An update is now
-- checked against the version before and after the change, like deployment_assignment_guard in V4.
-- Only the function changes; trg_plan_line_guard, the message and the SQLSTATE stay as they were.
create or replace function plan_line_guard() returns trigger
language plpgsql as $$
declare
    v_status varchar(10);
begin
    if tg_op in ('UPDATE', 'DELETE') then
        select status into v_status from plan_version where id = old.plan_version_id;
        if v_status = 'CONFIRMED' then
            raise exception 'plan version % is confirmed; its lines cannot be changed', old.plan_version_id
                using errcode = 'check_violation';
        end if;
    end if;

    if tg_op in ('INSERT', 'UPDATE') then
        select status into v_status from plan_version where id = new.plan_version_id;
        if v_status = 'CONFIRMED' then
            raise exception 'plan version % is confirmed; its lines cannot be changed', new.plan_version_id
                using errcode = 'check_violation';
        end if;
    end if;

    if tg_op = 'DELETE' then
        return old;
    end if;
    return new;
end
$$;
