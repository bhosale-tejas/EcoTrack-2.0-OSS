CREATE TABLE purchase(
 id BINARY(16) PRIMARY KEY,buyer BINARY(16) NOT NULL,address_snapshot VARCHAR(500) NOT NULL,
 total DECIMAL(19,2) NOT NULL CHECK(total>0),currency CHAR(3) NOT NULL, state VARCHAR(32) NOT NULL,
 expires DATETIME(6) NOT NULL, created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
 commission_rate DECIMAL(8,5) NOT NULL, tax_rate DECIMAL(8,5) NOT NULL, return_days INT NOT NULL
);
CREATE INDEX buyer_history ON purchase(buyer,created_at);
CREATE INDEX expiry_scan ON purchase(state,expires);
CREATE TABLE seller_order(
 id BINARY(16) PRIMARY KEY,purchase_id BINARY(16) NOT NULL,seller BINARY(16) NOT NULL,
 subtotal DECIMAL(19,2) NOT NULL,commission DECIMAL(19,2) NOT NULL,state VARCHAR(32) NOT NULL,
 tracking VARCHAR(191),delivered DATETIME(6), refundable DECIMAL(19,2) NOT NULL DEFAULT 0,
 refunded DECIMAL(19,2) NOT NULL DEFAULT 0, UNIQUE(purchase_id,seller),
 FOREIGN KEY(purchase_id) REFERENCES purchase(id),CHECK(refunded>=0 AND refunded<=refundable AND refundable<=subtotal)
);
CREATE INDEX fulfillment ON seller_order(seller,state);
CREATE TABLE order_line(
 id BINARY(16) PRIMARY KEY,seller_order_id BINARY(16) NOT NULL,product_id BINARY(16) NOT NULL,
 title_snapshot VARCHAR(191) NOT NULL,unit_price DECIMAL(19,2) NOT NULL,discount DECIMAL(19,2) NOT NULL,
 tax DECIMAL(19,2) NOT NULL,quantity INT NOT NULL CHECK(quantity>0), line_total DECIMAL(19,2) NOT NULL,
 FOREIGN KEY(seller_order_id) REFERENCES seller_order(id), FOREIGN KEY(product_id) REFERENCES product(id)
);
CREATE TABLE reservation(order_line_id BINARY(16) PRIMARY KEY, quantity INT NOT NULL,expires DATETIME(6) NOT NULL,state VARCHAR(16) NOT NULL,
 FOREIGN KEY(order_line_id) REFERENCES order_line(id));
CREATE TABLE payment(
 id BINARY(16) PRIMARY KEY,purchase_id BINARY(16) NOT NULL UNIQUE,gateway_order VARCHAR(80) NOT NULL UNIQUE,
 gateway_payment VARCHAR(80) UNIQUE,amount DECIMAL(19,2) NOT NULL,currency CHAR(3) NOT NULL,state VARCHAR(32) NOT NULL,
 captured DATETIME(6),refunded DECIMAL(19,2) NOT NULL DEFAULT 0,CHECK(refunded BETWEEN 0 AND amount),
 FOREIGN KEY(purchase_id) REFERENCES purchase(id)
);
CREATE TABLE mock_charge(gateway_order VARCHAR(80) PRIMARY KEY, gateway_payment VARCHAR(80) UNIQUE,paise BIGINT NOT NULL,currency CHAR(3) NOT NULL,state VARCHAR(16) NOT NULL,refunded BIGINT NOT NULL DEFAULT 0);
CREATE TABLE callback(id BINARY(16) PRIMARY KEY,provider_event VARCHAR(191) NOT NULL UNIQUE,digest CHAR(64) NOT NULL,received DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6));
CREATE TABLE return_request(id BINARY(16) PRIMARY KEY,order_line_id BINARY(16) NOT NULL UNIQUE,quantity INT NOT NULL,reason VARCHAR(191) NOT NULL,state VARCHAR(24) NOT NULL,amount DECIMAL(19,2) NOT NULL, FOREIGN KEY(order_line_id) REFERENCES order_line(id));
CREATE TABLE refund(id BINARY(16) PRIMARY KEY,payment_id BINARY(16) NOT NULL,seller_order_id BINARY(16) NOT NULL,
 amount DECIMAL(19,2) NOT NULL CHECK(amount>0), gateway_ref VARCHAR(80) NOT NULL UNIQUE,reason VARCHAR(191) NOT NULL,created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(payment_id) REFERENCES payment(id),FOREIGN KEY(seller_order_id) REFERENCES seller_order(id));
CREATE TABLE settlement(id BINARY(16) PRIMARY KEY,seller_order_id BINARY(16) NOT NULL UNIQUE, amount DECIMAL(19,2) NOT NULL CHECK(amount>=0),created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6), FOREIGN KEY(seller_order_id) REFERENCES seller_order(id));
CREATE TABLE invoice(id BINARY(16) PRIMARY KEY,seller_order_id BINARY(16) UNIQUE NOT NULL,snapshot TEXT NOT NULL,created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6), FOREIGN KEY(seller_order_id) REFERENCES seller_order(id));
CREATE TABLE financial_entry(id BIGINT AUTO_INCREMENT PRIMARY KEY,seller_order_id BINARY(16) NOT NULL,source_key VARCHAR(191) NOT NULL UNIQUE,kind VARCHAR(32) NOT NULL,debit DECIMAL(19,2) NOT NULL,credit DECIMAL(19,2) NOT NULL,created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),FOREIGN KEY(seller_order_id) REFERENCES seller_order(id),CHECK(debit>=0 AND credit>=0 AND (debit=0 OR credit=0)));
CREATE TABLE order_history(id BIGINT AUTO_INCREMENT PRIMARY KEY,purchase_id BINARY(16) NOT NULL,seller_order_id BINARY(16),actor BINARY(16) NOT NULL,state VARCHAR(40) NOT NULL,created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),FOREIGN KEY(purchase_id) REFERENCES purchase(id));
CREATE TABLE outbox(id BINARY(16) PRIMARY KEY,aggregate_ref BINARY(16) NOT NULL,sequence_no BIGINT NOT NULL,
 event_type VARCHAR(96) NOT NULL,payload TEXT NOT NULL,correlation_id VARCHAR(64) NOT NULL,
 created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),sent_at DATETIME(6),attempts INT DEFAULT 0 NOT NULL,
 retry_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),UNIQUE(aggregate_ref,sequence_no));
CREATE VIEW delivered_sale AS
 SELECT v.* FROM verified_line v JOIN order_line l ON l.id=v.id AND l.product_id=v.product_id
 JOIN seller_order s ON s.id=l.seller_order_id JOIN purchase p ON p.id=s.purchase_id AND p.buyer=v.buyer
 JOIN payment m ON m.purchase_id=p.id WHERE m.captured IS NOT NULL AND s.delivered IS NOT NULL;
