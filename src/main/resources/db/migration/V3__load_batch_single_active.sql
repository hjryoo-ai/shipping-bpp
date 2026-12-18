-- INV-L2: at most one unfinished load batch per source and feed. The application claims the
-- (source, feed) when a load is submitted; this index is the second line of defence.
create unique index uq_load_batch_active on load_batch (source_system, feed)
    where status in ('RECEIVING', 'STAGED');
