SET @ddl = IF(EXISTS(
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='arrival' AND index_name='arrival_by_time'
    GROUP BY index_name HAVING GROUP_CONCAT(column_name ORDER BY seq_in_index)='property_id,check_in_date,reservation_status,check_in_at,reservation_id'
), 'SELECT 1', 'CREATE INDEX arrival_by_time ON arrival(property_id,check_in_date,reservation_status,check_in_at,reservation_id)');
PREPARE apply_index FROM @ddl;
EXECUTE apply_index;
DEALLOCATE PREPARE apply_index;
