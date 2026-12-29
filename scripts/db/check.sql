-- 核对订单、付款及裁决。所有异常计数都必须为零。
SELECT '占用不唯一或商品状态不符',COUNT(*) FROM (
  SELECT p.product_id FROM product p
  LEFT JOIN trade_order o ON o.occupied_product_id=p.product_id
  GROUP BY p.product_id,p.sale_status
  HAVING COUNT(o.order_id)<>IF(p.sale_status='RESERVED',1,0)
) bad
UNION ALL
SELECT '快照缺失或与订单不符',COUNT(*) FROM trade_order o
LEFT JOIN order_snapshot s ON s.order_id=o.order_id
WHERE s.order_id IS NULL OR s.product_id<>o.product_id OR s.seller_id<>o.seller_id
  OR s.agreed_fen<>o.agreed_fen OR JSON_LENGTH(s.image_refs)=0
UNION ALL
SELECT '多余的订单快照',COUNT(*) FROM order_snapshot s
LEFT JOIN trade_order o ON o.order_id=s.order_id WHERE o.order_id IS NULL
UNION ALL
SELECT '订单快照缺图',COUNT(*) FROM order_snapshot s
JOIN JSON_TABLE(s.image_refs,'$[*]' COLUMNS(uri VARCHAR(512) PATH '$')) AS i
LEFT JOIN upload u ON u.image_id=SUBSTRING_INDEX(i.uri,'/',-1)
WHERE u.image_id IS NULL OR u.expires_at IS NOT NULL
UNION ALL
SELECT '商品或案件图片引用失效',COUNT(*) FROM (
  SELECT image_id id FROM product_image
  UNION ALL SELECT source_ref id FROM evidence WHERE source_type='IMAGE'
) images LEFT JOIN upload u ON images.id=u.image_id
WHERE u.image_id IS NULL OR u.expires_at IS NOT NULL
UNION ALL
SELECT '已入账付款与订单不符',COUNT(*) FROM trade_order o
LEFT JOIN payment_attempt p ON p.accepted_order_id=o.order_id
WHERE (p.attempt_id IS NOT NULL) <> (o.status IN ('PENDING_DELIVERY','COMPLETED','CANCELLING')
      OR (o.status='CANCELLED' AND o.cancel_reason='DECISION'))
  OR p.amount_fen<>o.agreed_fen OR p.status<>'SUCCESS' OR p.paid_at>=o.pay_deadline
UNION ALL
SELECT '付款流水与退款不符',COUNT(*) FROM payment_attempt p
LEFT JOIN refund r ON r.original_serial=p.gateway_serial
WHERE (p.status='SUCCESS' AND (p.gateway_serial IS NULL OR p.paid_at IS NULL
   OR (p.accepted=0 AND r.refund_id IS NULL)))
   OR p.amount_fen<>r.amount_fen
UNION ALL
SELECT '退款原款或凭证缺失',COUNT(*) FROM refund r
LEFT JOIN payment_attempt p ON p.gateway_serial=r.original_serial
WHERE p.status IS NULL OR p.status<>'SUCCESS'
  OR (r.status='SUCCESS' AND (r.refund_serial IS NULL OR r.refunded_at IS NULL))
UNION ALL
SELECT '案件与履约锁不符',COUNT(*) FROM dispute_case c
JOIN dispute_lock l ON l.case_id=c.case_id
WHERE (c.status='CLOSED')<>(l.active=0) OR c.order_id<>l.order_id
UNION ALL
SELECT '取消裁决与退款不符',COUNT(*) FROM refund r
JOIN resolution d ON r.resolution_id=d.resolution_id
JOIN dispute_case c ON d.case_id=c.case_id
JOIN trade_order o ON c.order_id=o.order_id
WHERE r.reason='DECISION' AND (
     (c.status='CLOSED' AND (r.status<>'SUCCESS' OR o.status<>'CANCELLED' OR o.cancel_reason<>'DECISION'))
  OR (c.status<>'CLOSED' AND o.status<>'CANCELLING'));
