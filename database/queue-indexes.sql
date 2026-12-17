SET @ddl = IF(EXISTS(
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='readiness_check' AND index_name='readiness_pending'
    GROUP BY index_name HAVING GROUP_CONCAT(column_name ORDER BY seq_in_index)='status,requested_at,check_id'
), 'SELECT 1', 'CREATE INDEX readiness_pending ON readiness_check(status,requested_at,check_id)');
PREPARE apply_index FROM @ddl;
EXECUTE apply_index;
DEALLOCATE PREPARE apply_index;
SET @ddl = IF(EXISTS(
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='scheduled_property_check' AND index_name='batch_pending'
    GROUP BY index_name HAVING GROUP_CONCAT(column_name ORDER BY seq_in_index)='status,updated_at,property_id,check_id'
), 'SELECT 1', 'CREATE INDEX batch_pending ON scheduled_property_check(status,updated_at,property_id,check_id)');
PREPARE apply_index FROM @ddl;
EXECUTE apply_index;
DEALLOCATE PREPARE apply_index;
