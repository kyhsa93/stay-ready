SET @ddl = IF(EXISTS(
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='event_inbox' AND index_name='inbox_notifications'
    GROUP BY index_name HAVING GROUP_CONCAT(column_name,':',collation ORDER BY seq_in_index)='property_id:A,received_at:D,producer:A,event_id:A'
), 'SELECT 1', 'CREATE INDEX inbox_notifications ON event_inbox(property_id,received_at DESC,producer,event_id)');
PREPARE apply_index FROM @ddl;
EXECUTE apply_index;
DEALLOCATE PREPARE apply_index;
