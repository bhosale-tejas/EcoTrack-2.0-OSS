CREATE TABLE community_lock(id INT PRIMARY KEY);
INSERT INTO community_lock VALUES(1);
CREATE TABLE receipt(owner_ref BINARY(16),request_id BINARY(16),digest CHAR(64) NOT NULL,result TEXT NOT NULL,created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),PRIMARY KEY(owner_ref,request_id));
CREATE TABLE profile_ref(account_ref BINARY(16) PRIMARY KEY,handle VARCHAR(32) NOT NULL UNIQUE);
CREATE TABLE community_group(id BINARY(16) PRIMARY KEY,owner_ref BINARY(16) NOT NULL,name VARCHAR(100) NOT NULL,visibility VARCHAR(16) NOT NULL);
CREATE TABLE membership(id BINARY(16) PRIMARY KEY,group_id BINARY(16) NOT NULL,member_ref BINARY(16) NOT NULL,member_role VARCHAR(16) NOT NULL,UNIQUE(group_id,member_ref),FOREIGN KEY(group_id) REFERENCES community_group(id));
CREATE TABLE post(seq BIGINT AUTO_INCREMENT PRIMARY KEY,id BINARY(16) UNIQUE NOT NULL,author BINARY(16) NOT NULL,body TEXT NOT NULL,region VARCHAR(16),visibility VARCHAR(16) NOT NULL,group_id BINARY(16),archived BOOLEAN NOT NULL DEFAULT FALSE,hidden BOOLEAN NOT NULL DEFAULT FALSE,created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),FOREIGN KEY(group_id) REFERENCES community_group(id));
CREATE INDEX regional ON post(region,seq);
CREATE TABLE post_tag(post_id BINARY(16),tag VARCHAR(64),PRIMARY KEY(post_id,tag),FOREIGN KEY(post_id) REFERENCES post(id));
CREATE TABLE mention(post_id BINARY(16),account_ref BINARY(16),PRIMARY KEY(post_id,account_ref),FOREIGN KEY(post_id) REFERENCES post(id));
CREATE TABLE reply(seq BIGINT AUTO_INCREMENT PRIMARY KEY,id BINARY(16) UNIQUE NOT NULL,post_id BINARY(16) NOT NULL,parent_id BINARY(16),author BINARY(16) NOT NULL,body TEXT NOT NULL,hidden BOOLEAN NOT NULL DEFAULT FALSE,FOREIGN KEY(post_id) REFERENCES post(id),FOREIGN KEY(parent_id) REFERENCES reply(id));
CREATE TABLE reaction(id BINARY(16) PRIMARY KEY,post_id BINARY(16) NOT NULL,actor BINARY(16) NOT NULL,kind VARCHAR(16) NOT NULL,UNIQUE(post_id,actor),FOREIGN KEY(post_id) REFERENCES post(id));
CREATE TABLE bookmark(id BINARY(16) PRIMARY KEY,post_id BINARY(16) NOT NULL,actor BINARY(16) NOT NULL,UNIQUE(post_id,actor),FOREIGN KEY(post_id) REFERENCES post(id));
CREATE TABLE follow(actor BINARY(16),target BINARY(16),PRIMARY KEY(actor,target));
CREATE TABLE campaign(id BINARY(16) PRIMARY KEY,organizer BINARY(16) NOT NULL,title VARCHAR(160) NOT NULL,starts DATETIME(6) NOT NULL,ends DATETIME(6) NOT NULL,group_id BINARY(16),CHECK(ends>starts),FOREIGN KEY(group_id) REFERENCES community_group(id));
CREATE TABLE participant(id BINARY(16) PRIMARY KEY,campaign_id BINARY(16) NOT NULL,citizen BINARY(16) NOT NULL,verified_by BINARY(16),verified_at DATETIME(6),UNIQUE(campaign_id,citizen),CHECK(verified_by<>citizen),FOREIGN KEY(campaign_id) REFERENCES campaign(id));
CREATE TABLE media(id BINARY(16) PRIMARY KEY,author BINARY(16) NOT NULL,post_id BINARY(16),participant_id BINARY(16),content MEDIUMBLOB NOT NULL,FOREIGN KEY(post_id) REFERENCES post(id),FOREIGN KEY(participant_id) REFERENCES participant(id),CHECK(post_id IS NULL OR participant_id IS NULL));
CREATE TABLE article_revision(id BINARY(16) PRIMARY KEY,article_ref BINARY(16) NOT NULL,revision INT NOT NULL,author BINARY(16) NOT NULL,source_uri VARCHAR(512) NOT NULL,body TEXT NOT NULL,publish_at DATETIME(6),UNIQUE(article_ref,revision));
CREATE TABLE moderation_case(id BINARY(16) PRIMARY KEY,resource BINARY(16) NOT NULL,reporter BINARY(16),reason VARCHAR(191) NOT NULL,ai_signal VARCHAR(32),decision VARCHAR(16),moderator BINARY(16),snapshot TEXT NOT NULL,UNIQUE(resource,reporter));
CREATE TABLE appeal(id BINARY(16) PRIMARY KEY,case_id BINARY(16) NOT NULL UNIQUE,citizen BINARY(16) NOT NULL,reason VARCHAR(191) NOT NULL,decision VARCHAR(16),reviewer BINARY(16),FOREIGN KEY(case_id) REFERENCES moderation_case(id));
CREATE TABLE community_audit(seq BIGINT AUTO_INCREMENT PRIMARY KEY,actor BINARY(16) NOT NULL,target BINARY(16) NOT NULL,operation VARCHAR(32) NOT NULL,reason VARCHAR(191) NOT NULL,created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6));
CREATE TABLE moderation_config(revision INT PRIMARY KEY,keyword VARCHAR(40) NOT NULL);
INSERT INTO moderation_config VALUES(1,'spam');
CREATE TABLE outbox(id BINARY(16) PRIMARY KEY,aggregate_ref BINARY(16) NOT NULL,sequence_no BIGINT NOT NULL,
 event_type VARCHAR(96) NOT NULL,payload TEXT NOT NULL,correlation_id VARCHAR(64) NOT NULL,
 created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),sent_at DATETIME(6),attempts INT DEFAULT 0 NOT NULL,
 retry_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),UNIQUE(aggregate_ref,sequence_no));
