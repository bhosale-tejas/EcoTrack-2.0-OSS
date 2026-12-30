CREATE TABLE market_lock(id INT PRIMARY KEY);
INSERT INTO market_lock VALUES(1);
CREATE TABLE category(
 id BINARY(16) PRIMARY KEY, seller BINARY(16) NOT NULL, label VARCHAR(191) NOT NULL,
 archived BOOLEAN DEFAULT FALSE NOT NULL, UNIQUE(seller,label)
);
CREATE TABLE product(
 id BINARY(16) PRIMARY KEY, seller BINARY(16) NOT NULL, category_id BINARY(16) NOT NULL,
 title VARCHAR(191) NOT NULL, description TEXT NOT NULL, price DECIMAL(19,2) NOT NULL CHECK(price>=0),
 stock INT NOT NULL CHECK(stock>=0), reserved INT NOT NULL DEFAULT 0, CHECK(reserved>=0 AND reserved<=stock),
 threshold INT NOT NULL CHECK(threshold>=0), archived BOOLEAN NOT NULL DEFAULT FALSE,
 version BIGINT NOT NULL DEFAULT 1, created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(category_id) REFERENCES category(id)
);
CREATE INDEX inventory ON product(seller,archived);
CREATE INDEX catalog ON product(archived,category_id,created_at);
CREATE TABLE product_image(
 id BINARY(16) PRIMARY KEY, seller BINARY(16) NOT NULL, product_id BINARY(16), position_no INT,
 object_key VARCHAR(191) NOT NULL UNIQUE, digest CHAR(64) NOT NULL,
 FOREIGN KEY(product_id) REFERENCES product(id)
);
CREATE INDEX gallery ON product_image(product_id,position_no);
CREATE TABLE offer(
 id BINARY(16) PRIMARY KEY, product_id BINARY(16) NOT NULL, discount DECIMAL(19,2) NOT NULL CHECK(discount>0),
 starts DATETIME(6) NOT NULL, ends DATETIME(6) NOT NULL, cancelled BOOLEAN NOT NULL DEFAULT FALSE,
 CHECK(ends>starts), FOREIGN KEY(product_id) REFERENCES product(id)
);
CREATE INDEX pricing ON offer(product_id,starts,ends);
CREATE TABLE basket_item(
 buyer BINARY(16) NOT NULL, kind VARCHAR(10) NOT NULL, product_id BINARY(16) NOT NULL,
 quantity INT NOT NULL CHECK(quantity>0), PRIMARY KEY(buyer,kind,product_id), FOREIGN KEY(product_id) REFERENCES product(id)
);
-- Read-only boundary for future delivery facts. No checkout or order writer.
CREATE TABLE verified_line(
 id BINARY(16) PRIMARY KEY, buyer BINARY(16) NOT NULL, product_id BINARY(16) NOT NULL,
 quantity INT NOT NULL CHECK(quantity>0), net_inr DECIMAL(19,2) NOT NULL CHECK(net_inr>=0),
 delivered_at DATETIME(6) NOT NULL, revoked BOOLEAN NOT NULL DEFAULT FALSE,
 FOREIGN KEY(product_id) REFERENCES product(id)
);
CREATE INDEX verified_buyer ON verified_line(buyer,product_id);
CREATE TABLE product_review(
 id BINARY(16) PRIMARY KEY, order_line_id BINARY(16) NOT NULL UNIQUE, buyer BINARY(16) NOT NULL,
 rating INT NOT NULL CHECK(rating BETWEEN 1 AND 5), comment TEXT NOT NULL, state VARCHAR(16) NOT NULL,
 FOREIGN KEY(order_line_id) REFERENCES verified_line(id)
);
CREATE TABLE audit_log(id BIGINT AUTO_INCREMENT PRIMARY KEY,actor BINARY(16) NOT NULL,operation VARCHAR(191) NOT NULL,
 target BINARY(16) NOT NULL,reason VARCHAR(191),correlation_id VARCHAR(64) NOT NULL,created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6));
CREATE TABLE request_key(actor BINARY(16) NOT NULL,operation VARCHAR(191) NOT NULL,key_hash CHAR(64) NOT NULL,
 request_hash CHAR(64) NOT NULL,result_json TEXT NOT NULL,PRIMARY KEY(actor,operation,key_hash));
