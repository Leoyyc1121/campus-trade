-- 新建空库后仅执行一次。不得对已有业务库重复初始化。
SET NAMES utf8mb4;
SET time_zone='+00:00';
CREATE TABLE account (
  user_id VARCHAR(32) NOT NULL,
  campus_subject_id VARCHAR(96) NOT NULL,
  role_code VARCHAR(16) NOT NULL,
  account_status VARCHAR(24) NOT NULL,
  created_at DATETIME(0) NOT NULL,
  PRIMARY KEY (user_id),
  UNIQUE KEY (campus_subject_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE user_profile (
  user_id VARCHAR(32) NOT NULL,
  nickname VARCHAR(64) NULL,
  campus VARCHAR(64) NULL,
  updated_at DATETIME(0) NOT NULL,
  PRIMARY KEY (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE verification_record (
  request_id VARCHAR(32) NOT NULL,
  user_id VARCHAR(32) NULL,
  campus_subject_id VARCHAR(96) NULL,
  result VARCHAR(24) NOT NULL,
  verified_at DATETIME(0) NOT NULL,
  PRIMARY KEY (request_id),
  KEY (user_id,verified_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE login_session (
  session_id VARCHAR(32) NOT NULL,
  user_id VARCHAR(32) NOT NULL,
  token_hash BINARY(32) NOT NULL,
  expires_at DATETIME(0) NOT NULL,
  status VARCHAR(16) NOT NULL,
  PRIMARY KEY (session_id),
  UNIQUE KEY (token_hash),
  KEY (user_id,status),
  KEY (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE notification (
  event_id VARCHAR(32) NOT NULL,
  recipient_id VARCHAR(32) NOT NULL,
  event_type VARCHAR(32) NOT NULL,
  target_id VARCHAR(32) NOT NULL,
  status VARCHAR(16) NOT NULL,
  created_at DATETIME(0) NOT NULL,
  status_at DATETIME(0) NULL,
  next_retry_at DATETIME(0) NULL,
  read_at DATETIME(0) NULL,
  PRIMARY KEY (event_id,recipient_id),
  KEY (recipient_id,created_at),
  KEY (status,next_retry_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE category (
  category_id VARCHAR(32) NOT NULL,
  parent_id VARCHAR(32) NULL,
  name VARCHAR(64) NOT NULL,
  level_no TINYINT NOT NULL,
  PRIMARY KEY (category_id),
  UNIQUE KEY (parent_id,name),
  CHECK (level_no in (1,2)),
  CHECK ((parent_id is null) = (level_no=1)),
  CHECK (parent_id<>category_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE product (
  product_id VARCHAR(32) NOT NULL,
  seller_id VARCHAR(32) NOT NULL,
  category_id VARCHAR(32) NOT NULL,
  title VARCHAR(128) NOT NULL,
  condition_description TEXT NOT NULL,
  campus VARCHAR(64) NOT NULL,
  delivery_area VARCHAR(128) NOT NULL,
  price_fen BIGINT NOT NULL,
  price_version INT NOT NULL,
  sale_status VARCHAR(24) NOT NULL,
  visibility VARCHAR(24) NOT NULL,
  seller_hidden TINYINT NOT NULL,
  published_at DATETIME(0) NOT NULL,
  PRIMARY KEY (product_id),
  KEY (sale_status,visibility,published_at,product_id),
  KEY (category_id,price_fen),
  KEY ix_product_filter (sale_status,visibility,category_id,campus,price_fen),
  KEY (seller_id,published_at),
  CHECK (price_fen BETWEEN 1 AND 9999999)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE product_image (
  image_id VARCHAR(32) NOT NULL,
  product_id VARCHAR(32) NOT NULL,
  uri VARCHAR(512) NOT NULL,
  position_no TINYINT NOT NULL,
  PRIMARY KEY (image_id),
  UNIQUE KEY (product_id,position_no),
  CHECK (position_no BETWEEN 1 AND 6)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE favorite (
  user_id VARCHAR(32) NOT NULL,
  product_id VARCHAR(32) NOT NULL,
  created_at DATETIME(0) NOT NULL,
  PRIMARY KEY (user_id,product_id),
  KEY (user_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE conversation (
  conversation_id VARCHAR(32) NOT NULL,
  product_id VARCHAR(32) NOT NULL,
  buyer_id VARCHAR(32) NOT NULL,
  seller_id VARCHAR(32) NOT NULL,
  buyer_folded TINYINT NOT NULL,
  seller_folded TINYINT NOT NULL,
  PRIMARY KEY (conversation_id),
  UNIQUE KEY (product_id,buyer_id,seller_id),
  CHECK (buyer_id<>seller_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE chat_message (
  message_id VARCHAR(32) NOT NULL,
  conversation_id VARCHAR(32) NOT NULL,
  sender_id VARCHAR(32) NOT NULL,
  client_message_id VARCHAR(32) NOT NULL,
  body TEXT NOT NULL,
  sent_at DATETIME(0) NOT NULL,
  PRIMARY KEY (message_id),
  UNIQUE KEY (conversation_id,sender_id,client_message_id),
  KEY (conversation_id,sent_at,message_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE bargain_offer (
  offer_id VARCHAR(32) NOT NULL,
  product_id VARCHAR(32) NOT NULL,
  buyer_id VARCHAR(32) NOT NULL,
  price_version INT NOT NULL,
  active_round_no INT NOT NULL,
  status VARCHAR(24) NOT NULL,
  open_buyer_id VARCHAR(32) GENERATED ALWAYS AS (if(status='OPEN',buyer_id,null)) STORED,
  PRIMARY KEY (offer_id),
  UNIQUE KEY (product_id,open_buyer_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE offer_round (
  offer_id VARCHAR(32) NOT NULL,
  round_no INT NOT NULL,
  proposer_id VARCHAR(32) NOT NULL,
  amount_fen BIGINT NOT NULL,
  proposed_at DATETIME(0) NOT NULL,
  PRIMARY KEY (offer_id,round_no),
  CHECK (amount_fen BETWEEN 1 AND 9999999)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE trade_order (
  order_id VARCHAR(32) NOT NULL,
  product_id VARCHAR(32) NOT NULL,
  buyer_id VARCHAR(32) NOT NULL,
  seller_id VARCHAR(32) NOT NULL,
  request_key VARCHAR(32) NOT NULL,
  offer_id VARCHAR(32) NULL,
  round_no INT NULL,
  agreed_fen BIGINT NOT NULL,
  rule_version_id VARCHAR(32) NOT NULL,
  created_at DATETIME(0) NOT NULL,
  pay_deadline DATETIME(0) NOT NULL,
  status VARCHAR(24) NOT NULL,
  occupied_product_id VARCHAR(32) GENERATED ALWAYS AS (if(status in ('PENDING_PAYMENT','PENDING_DELIVERY','CANCELLING'),product_id,null)) STORED,
  delivered_at DATETIME(0) NULL,
  completed_at DATETIME(0) NULL,
  cancelled_at DATETIME(0) NULL,
  cancel_reason VARCHAR(24) NULL,
  PRIMARY KEY (order_id),
  UNIQUE KEY (buyer_id,request_key),
  UNIQUE KEY (offer_id,round_no),
  UNIQUE KEY (occupied_product_id),
  KEY (buyer_id,created_at),
  KEY (seller_id,created_at),
  KEY (completed_at),
  KEY (cancelled_at),
  KEY (status,pay_deadline),
  CHECK ((offer_id is null)=(round_no is null)),
  CHECK (buyer_id<>seller_id),
  CHECK (pay_deadline>created_at),
  CHECK (agreed_fen BETWEEN 1 AND 9999999)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE order_snapshot (
  order_id VARCHAR(32) NOT NULL,
  product_id VARCHAR(32) NOT NULL,
  seller_id VARCHAR(32) NOT NULL,
  title VARCHAR(128) NOT NULL,
  condition_description TEXT NOT NULL,
  image_refs JSON NOT NULL,
  listed_fen BIGINT NOT NULL,
  agreed_fen BIGINT NOT NULL,
  category_at_order VARCHAR(32) NOT NULL,
  price_version INT NOT NULL,
  PRIMARY KEY (order_id),
  KEY (category_at_order,order_id),
  CHECK (listed_fen BETWEEN 1 AND 9999999),
  CHECK (agreed_fen BETWEEN 1 AND 9999999)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE payment_attempt (
  attempt_id VARCHAR(32) NOT NULL,
  order_id VARCHAR(32) NOT NULL,
  request_key VARCHAR(32) NOT NULL,
  amount_fen BIGINT NOT NULL,
  requested_at DATETIME(0) NOT NULL,
  gateway_serial VARCHAR(64) NULL,
  paid_at DATETIME(0) NULL,
  status VARCHAR(24) NOT NULL,
  accepted TINYINT NOT NULL,
  accepted_order_id VARCHAR(32) GENERATED ALWAYS AS (if(accepted=1,order_id,null)) STORED,
  PRIMARY KEY (attempt_id),
  UNIQUE KEY (order_id,request_key),
  UNIQUE KEY (gateway_serial),
  UNIQUE KEY (accepted_order_id),
  KEY (status,requested_at),
  CHECK (amount_fen BETWEEN 1 AND 9999999)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE refund (
  refund_id VARCHAR(32) NOT NULL,
  original_serial VARCHAR(64) NOT NULL,
  resolution_id VARCHAR(32) NULL,
  amount_fen BIGINT NOT NULL,
  reason VARCHAR(24) NOT NULL,
  status VARCHAR(24) NOT NULL,
  refund_serial VARCHAR(64) NULL,
  requested_at DATETIME(0) NOT NULL,
  refunded_at DATETIME(0) NULL,
  PRIMARY KEY (refund_id),
  UNIQUE KEY (original_serial),
  UNIQUE KEY (resolution_id),
  UNIQUE KEY (refund_serial),
  KEY (status,requested_at),
  CHECK (amount_fen BETWEEN 1 AND 9999999)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE meeting (
  meeting_id VARCHAR(32) NOT NULL,
  order_id VARCHAR(32) NOT NULL,
  version_no INT NOT NULL,
  proposer_id VARCHAR(32) NOT NULL,
  venue VARCHAR(128) NOT NULL,
  scheduled_at DATETIME(0) NOT NULL,
  status VARCHAR(24) NOT NULL,
  updated_at DATETIME(0) NOT NULL,
  active_slot TINYINT GENERATED ALWAYS AS (case status when 'PENDING' then 1 when 'CONFIRMED' then 2 end) STORED,
  PRIMARY KEY (meeting_id),
  UNIQUE KEY (order_id,version_no),
  UNIQUE KEY (order_id,active_slot)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE review (
  review_id VARCHAR(32) NOT NULL,
  order_id VARCHAR(32) NOT NULL,
  reviewer_id VARCHAR(32) NOT NULL,
  rating TINYINT NOT NULL,
  body TEXT NULL,
  status VARCHAR(16) NOT NULL,
  created_at DATETIME(0) NOT NULL,
  PRIMARY KEY (review_id),
  UNIQUE KEY (order_id,reviewer_id),
  CHECK (rating BETWEEN 1 AND 5)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE credit_ledger (
  user_id VARCHAR(32) NOT NULL,
  opening_score INT NOT NULL,
  PRIMARY KEY (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE credit_event (
  event_id VARCHAR(32) NOT NULL,
  user_id VARCHAR(32) NOT NULL,
  source_type VARCHAR(24) NOT NULL,
  source_id VARCHAR(32) NOT NULL,
  delta INT NOT NULL,
  reversal_of VARCHAR(32) NULL,
  occurred_at DATETIME(0) NOT NULL,
  PRIMARY KEY (event_id),
  UNIQUE KEY (source_type,source_id),
  UNIQUE KEY (reversal_of),
  KEY (user_id,occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE dispute_case (
  case_id VARCHAR(32) NOT NULL,
  case_type VARCHAR(24) NOT NULL,
  target_type VARCHAR(24) NOT NULL,
  target_id VARCHAR(32) NOT NULL,
  order_id VARCHAR(32) NULL,
  handler_id VARCHAR(32) NULL,
  status VARCHAR(24) NOT NULL,
  accepted_at DATETIME(0) NOT NULL,
  closed_at DATETIME(0) NULL,
  PRIMARY KEY (case_id),
  KEY (target_type,target_id,case_type,status),
  KEY (handler_id,status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE report (
  report_id VARCHAR(32) NOT NULL,
  case_id VARCHAR(32) NULL,
  reporter_id VARCHAR(32) NOT NULL,
  respondent_id VARCHAR(32) NOT NULL,
  target_ref VARCHAR(80) NOT NULL,
  request_key VARCHAR(32) NOT NULL,
  reason TEXT NOT NULL,
  filed_at DATETIME(0) NOT NULL,
  PRIMARY KEY (report_id),
  UNIQUE KEY (reporter_id,request_key),
  KEY (case_id,filed_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE evidence (
  evidence_id VARCHAR(32) NOT NULL,
  case_id VARCHAR(32) NOT NULL,
  submitter_id VARCHAR(32) NOT NULL,
  source_type VARCHAR(24) NOT NULL,
  source_ref VARCHAR(512) NOT NULL,
  snapshot JSON NOT NULL,
  access_scope VARCHAR(24) NOT NULL,
  captured_at DATETIME(0) NOT NULL,
  PRIMARY KEY (evidence_id),
  KEY (case_id,captured_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE dispute_lock (
  case_id VARCHAR(32) NOT NULL,
  order_id VARCHAR(32) NOT NULL,
  active TINYINT NOT NULL,
  acquired_at DATETIME(0) NOT NULL,
  released_at DATETIME(0) NULL,
  PRIMARY KEY (case_id),
  KEY (order_id,active)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE resolution (
  resolution_id VARCHAR(32) NOT NULL,
  case_id VARCHAR(32) NOT NULL,
  handler_id VARCHAR(32) NOT NULL,
  decision VARCHAR(32) NOT NULL,
  reason TEXT NOT NULL,
  liable_user_id VARCHAR(32) NULL,
  recorded_at DATETIME(0) NOT NULL,
  applied_at DATETIME(0) NULL,
  PRIMARY KEY (resolution_id),
  UNIQUE KEY (case_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE risk_alert (
  alert_id VARCHAR(32) NOT NULL,
  rule_code VARCHAR(32) NOT NULL,
  subject_id VARCHAR(80) NOT NULL,
  window_start DATETIME(0) NOT NULL,
  window_end DATETIME(0) NOT NULL,
  case_id VARCHAR(32) NULL,
  status VARCHAR(16) NOT NULL,
  reason TEXT NULL,
  PRIMARY KEY (alert_id),
  UNIQUE KEY (rule_code,subject_id,window_start,window_end),
  KEY (status,window_end)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE rule_version (
  rule_version_id VARCHAR(32) NOT NULL,
  effective_at DATETIME(0) NOT NULL,
  pay_minutes INT NOT NULL,
  alert_rules JSON NOT NULL,
  credit_rules JSON NOT NULL,
  PRIMARY KEY (rule_version_id),
  UNIQUE KEY (effective_at),
  CHECK (pay_minutes>0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE audit_log (
  log_id VARCHAR(32) NOT NULL,
  actor_id VARCHAR(32) NULL,
  actor_type VARCHAR(16) NOT NULL,
  object_type VARCHAR(32) NOT NULL,
  object_id VARCHAR(32) NOT NULL,
  action VARCHAR(48) NOT NULL,
  source_ref VARCHAR(128) NOT NULL,
  occurred_at DATETIME(0) NOT NULL,
  PRIMARY KEY (log_id),
  KEY (object_type,object_id,occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE upload (
  image_id VARCHAR(32) NOT NULL,
  owner_id VARCHAR(32) NOT NULL,
  purpose VARCHAR(16) NOT NULL,
  file_path VARCHAR(512) NOT NULL,
  expires_at DATETIME NULL,
  PRIMARY KEY (image_id),
  KEY (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE product_moderation (
  moderation_id VARCHAR(32) NOT NULL,
  product_id VARCHAR(32) NOT NULL,
  actor_id VARCHAR(32) NOT NULL,
  action VARCHAR(24) NOT NULL,
  reason TEXT NOT NULL,
  source_ref VARCHAR(32) NOT NULL,
  occurred_at DATETIME NOT NULL,
  PRIMARY KEY (moderation_id),
  KEY (product_id,occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

ALTER TABLE user_profile ADD FOREIGN KEY (user_id) REFERENCES account(user_id);
ALTER TABLE verification_record ADD FOREIGN KEY (user_id) REFERENCES account(user_id);
ALTER TABLE login_session ADD FOREIGN KEY (user_id) REFERENCES account(user_id);
ALTER TABLE notification ADD FOREIGN KEY (recipient_id) REFERENCES account(user_id);
ALTER TABLE category ADD FOREIGN KEY (parent_id) REFERENCES category(category_id);
ALTER TABLE product ADD FOREIGN KEY (seller_id) REFERENCES account(user_id);
ALTER TABLE product ADD FOREIGN KEY (category_id) REFERENCES category(category_id);
ALTER TABLE product_image ADD FOREIGN KEY (product_id) REFERENCES product(product_id);
ALTER TABLE favorite ADD FOREIGN KEY (user_id) REFERENCES account(user_id);
ALTER TABLE favorite ADD FOREIGN KEY (product_id) REFERENCES product(product_id);
ALTER TABLE conversation ADD FOREIGN KEY (product_id) REFERENCES product(product_id);
ALTER TABLE conversation ADD FOREIGN KEY (buyer_id) REFERENCES account(user_id);
ALTER TABLE conversation ADD FOREIGN KEY (seller_id) REFERENCES account(user_id);
ALTER TABLE chat_message ADD FOREIGN KEY (conversation_id) REFERENCES conversation(conversation_id);
ALTER TABLE chat_message ADD FOREIGN KEY (sender_id) REFERENCES account(user_id);
ALTER TABLE bargain_offer ADD FOREIGN KEY (product_id) REFERENCES product(product_id);
ALTER TABLE bargain_offer ADD FOREIGN KEY (buyer_id) REFERENCES account(user_id);
ALTER TABLE offer_round ADD FOREIGN KEY (offer_id) REFERENCES bargain_offer(offer_id);
ALTER TABLE offer_round ADD FOREIGN KEY (proposer_id) REFERENCES account(user_id);
ALTER TABLE trade_order ADD FOREIGN KEY (product_id) REFERENCES product(product_id);
ALTER TABLE trade_order ADD FOREIGN KEY (buyer_id) REFERENCES account(user_id);
ALTER TABLE trade_order ADD FOREIGN KEY (seller_id) REFERENCES account(user_id);
ALTER TABLE trade_order ADD FOREIGN KEY (offer_id) REFERENCES bargain_offer(offer_id);
ALTER TABLE trade_order ADD FOREIGN KEY (rule_version_id) REFERENCES rule_version(rule_version_id);
ALTER TABLE order_snapshot ADD FOREIGN KEY (order_id) REFERENCES trade_order(order_id);
ALTER TABLE order_snapshot ADD FOREIGN KEY (product_id) REFERENCES product(product_id);
ALTER TABLE order_snapshot ADD FOREIGN KEY (seller_id) REFERENCES account(user_id);
ALTER TABLE order_snapshot ADD FOREIGN KEY (category_at_order) REFERENCES category(category_id);
ALTER TABLE payment_attempt ADD FOREIGN KEY (order_id) REFERENCES trade_order(order_id);
ALTER TABLE refund ADD FOREIGN KEY (original_serial) REFERENCES payment_attempt(gateway_serial);
ALTER TABLE refund ADD FOREIGN KEY (resolution_id) REFERENCES resolution(resolution_id);
ALTER TABLE meeting ADD FOREIGN KEY (order_id) REFERENCES trade_order(order_id);
ALTER TABLE meeting ADD FOREIGN KEY (proposer_id) REFERENCES account(user_id);
ALTER TABLE review ADD FOREIGN KEY (order_id) REFERENCES trade_order(order_id);
ALTER TABLE review ADD FOREIGN KEY (reviewer_id) REFERENCES account(user_id);
ALTER TABLE credit_ledger ADD FOREIGN KEY (user_id) REFERENCES account(user_id);
ALTER TABLE credit_event ADD FOREIGN KEY (user_id) REFERENCES credit_ledger(user_id);
ALTER TABLE credit_event ADD FOREIGN KEY (reversal_of) REFERENCES credit_event(event_id);
ALTER TABLE dispute_case ADD FOREIGN KEY (order_id) REFERENCES trade_order(order_id);
ALTER TABLE dispute_case ADD FOREIGN KEY (handler_id) REFERENCES account(user_id);
ALTER TABLE report ADD FOREIGN KEY (case_id) REFERENCES dispute_case(case_id);
ALTER TABLE report ADD FOREIGN KEY (reporter_id) REFERENCES account(user_id);
ALTER TABLE report ADD FOREIGN KEY (respondent_id) REFERENCES account(user_id);
ALTER TABLE evidence ADD FOREIGN KEY (case_id) REFERENCES dispute_case(case_id);
ALTER TABLE evidence ADD FOREIGN KEY (submitter_id) REFERENCES account(user_id);
ALTER TABLE dispute_lock ADD FOREIGN KEY (case_id) REFERENCES dispute_case(case_id);
ALTER TABLE dispute_lock ADD FOREIGN KEY (order_id) REFERENCES trade_order(order_id);
ALTER TABLE resolution ADD FOREIGN KEY (case_id) REFERENCES dispute_case(case_id);
ALTER TABLE resolution ADD FOREIGN KEY (handler_id) REFERENCES account(user_id);
ALTER TABLE resolution ADD FOREIGN KEY (liable_user_id) REFERENCES account(user_id);
ALTER TABLE risk_alert ADD FOREIGN KEY (case_id) REFERENCES dispute_case(case_id);
ALTER TABLE upload ADD FOREIGN KEY (owner_id) REFERENCES account(user_id);
ALTER TABLE product_moderation ADD FOREIGN KEY (product_id) REFERENCES product(product_id);
ALTER TABLE product_moderation ADD FOREIGN KEY (actor_id) REFERENCES account(user_id);
ALTER TABLE trade_order ADD FOREIGN KEY (offer_id,round_no) REFERENCES offer_round(offer_id,round_no);
ALTER TABLE audit_log ADD FOREIGN KEY (actor_id) REFERENCES account(user_id);
