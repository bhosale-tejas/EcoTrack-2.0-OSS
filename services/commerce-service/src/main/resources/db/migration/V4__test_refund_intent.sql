CREATE TABLE test_refund_intent (
  id BINARY(16) PRIMARY KEY,
  payment_id BINARY(16) NOT NULL UNIQUE,
  seller_order_id BINARY(16) NOT NULL,
  actor BINARY(16) NOT NULL,
  amount DECIMAL(19,2) NOT NULL CHECK(amount>0),
  reason VARCHAR(191) NOT NULL,
  created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
  FOREIGN KEY(payment_id) REFERENCES payment(id),
  FOREIGN KEY(seller_order_id) REFERENCES seller_order(id)
);
