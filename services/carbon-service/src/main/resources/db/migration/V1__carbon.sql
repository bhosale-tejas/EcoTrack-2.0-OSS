CREATE TABLE carbon_lock(id INT PRIMARY KEY);
INSERT INTO carbon_lock VALUES(1);
CREATE TABLE receipt(owner_ref BINARY(16),request_id BINARY(16),digest CHAR(64) NOT NULL,result TEXT NOT NULL,created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),PRIMARY KEY(owner_ref,request_id));
CREATE TABLE factor(
 id BINARY(16) PRIMARY KEY, activity VARCHAR(24) NOT NULL, region VARCHAR(16) NOT NULL, unit VARCHAR(16) NOT NULL,
 coefficient DECIMAL(22,9) NOT NULL CHECK(coefficient>=0), revision INT NOT NULL, effective DATE NOT NULL,
 source VARCHAR(191) NOT NULL, methodology VARCHAR(191) NOT NULL, author BINARY(16), reason VARCHAR(191) NOT NULL,
 created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
 UNIQUE(region,unit,activity,revision), UNIQUE(region,activity,effective)
);
INSERT INTO factor(id,activity,region,unit,coefficient,revision,effective,source,methodology,reason) VALUES(X'00000000000000000000000000000001','transport','IN','km',0.15,1,'2000-01-01','Synthetic fixture v1','Direct multiplication in kg CO2e per km','Development only');
INSERT INTO factor(id,activity,region,unit,coefficient,revision,effective,source,methodology,reason) VALUES(X'00000000000000000000000000000002','electricity','IN','kWh',0.7,1,'2000-01-01','Synthetic fixture v1','Direct multiplication in kg CO2e per kWh','Development only');
INSERT INTO factor(id,activity,region,unit,coefficient,revision,effective,source,methodology,reason) VALUES(X'00000000000000000000000000000003','cooking','IN','kg LPG',3,1,'2000-01-01','Synthetic fixture v1','Direct multiplication in kg CO2e per kg LPG','Development only');
INSERT INTO factor(id,activity,region,unit,coefficient,revision,effective,source,methodology,reason) VALUES(X'00000000000000000000000000000004','food','IN','meal',1.5,1,'2000-01-01','Synthetic fixture v1','Direct multiplication in kg CO2e per meal','Development only');
INSERT INTO factor(id,activity,region,unit,coefficient,revision,effective,source,methodology,reason) VALUES(X'00000000000000000000000000000005','shopping','IN','INR',0.01,1,'2000-01-01','Synthetic fixture v1','Direct multiplication in kg CO2e per INR','Development only');
INSERT INTO factor(id,activity,region,unit,coefficient,revision,effective,source,methodology,reason) VALUES(X'00000000000000000000000000000006','waste','IN','kg',0.4,1,'2000-01-01','Synthetic fixture v1','Direct multiplication in kg CO2e per kg','Development only');
CREATE TABLE assessment(
 id BINARY(16) PRIMARY KEY,citizen BINARY(16) NOT NULL,starts DATE NOT NULL,ends DATE NOT NULL,
 total DECIMAL(22,9) NOT NULL CHECK(total>=0),kind VARCHAR(12) NOT NULL,base_id BINARY(16),
 created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6), CHECK(ends>starts),
 actual_start DATE GENERATED ALWAYS AS (CASE WHEN kind='ACTUAL' THEN starts ELSE NULL END),
 UNIQUE(citizen,actual_start),FOREIGN KEY(base_id) REFERENCES assessment(id)
);
CREATE TABLE activity_entry(
 id BINARY(16) PRIMARY KEY,citizen BINARY(16) NOT NULL,starts DATE NOT NULL,activity VARCHAR(24) NOT NULL,
 assessment_id BINARY(16),factor_id BINARY(16) NOT NULL,quantity DECIMAL(22,9) NOT NULL CHECK(quantity>=0),
 unit VARCHAR(16) NOT NULL,co2e DECIMAL(22,9) NOT NULL CHECK(co2e>=0),scenario BOOLEAN NOT NULL,
 actual_start DATE GENERATED ALWAYS AS (CASE WHEN scenario=FALSE THEN starts ELSE NULL END),
 UNIQUE(citizen,actual_start,activity),UNIQUE(assessment_id,activity),
 FOREIGN KEY(assessment_id) REFERENCES assessment(id),FOREIGN KEY(factor_id) REFERENCES factor(id)
);
CREATE TABLE goal(id BINARY(16) PRIMARY KEY,citizen BINARY(16) NOT NULL,target DECIMAL(22,9) NOT NULL CHECK(target>=0),deadline DATETIME(6) NOT NULL,UNIQUE(citizen,deadline));
CREATE TABLE recommendation(assessment_id BINARY(16) NOT NULL, detail VARCHAR(400) NOT NULL,FOREIGN KEY(assessment_id) REFERENCES assessment(id));
CREATE TABLE eligibility(assessment_id BINARY(16) PRIMARY KEY,policy_version INT NOT NULL,source_key VARCHAR(191) UNIQUE NOT NULL,FOREIGN KEY(assessment_id) REFERENCES assessment(id));
CREATE TABLE outbox(id BINARY(16) PRIMARY KEY,aggregate_ref BINARY(16) NOT NULL,sequence_no BIGINT NOT NULL,
 event_type VARCHAR(96) NOT NULL,payload TEXT NOT NULL,correlation_id VARCHAR(64) NOT NULL,
 created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),sent_at DATETIME(6),attempts INT DEFAULT 0 NOT NULL,
 retry_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),UNIQUE(aggregate_ref,sequence_no));
