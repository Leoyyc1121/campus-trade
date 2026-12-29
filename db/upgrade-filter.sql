-- 已有 V4.2 库升级。由维护账号在所选数据库执行，仅补缺失的索引。
SET @filter_ddl=IF(EXISTS (
    SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
    AND table_name='product' AND index_name='ix_product_filter'
), 'SELECT 1', 'CREATE INDEX ix_product_filter ON product(sale_status,visibility,category_id,campus,price_fen)');
PREPARE campus_add_filter FROM @filter_ddl;
EXECUTE campus_add_filter;
DEALLOCATE PREPARE campus_add_filter;
