-- USC Marketplace: database tables (section 15, Saved Data)
-- Run this once in MySQL Workbench after creating the usc_marketplace database
-- (Deployment document, Database setup, steps 2 and 3).
-- Every table uses CREATE TABLE IF NOT EXISTS, so running it again does not delete any data.

USE usc_marketplace;

-- Accounts. Only @usc.edu emails, one account per email.
CREATE TABLE IF NOT EXISTS users (
  user_id             INT AUTO_INCREMENT PRIMARY KEY,
  full_name           VARCHAR(50)  NOT NULL,
  email               VARCHAR(254) NOT NULL,
  password_hash       VARCHAR(255) NOT NULL,
  account_type        ENUM('STUDENT', 'ALUMNI') NOT NULL,
  role                ENUM('USER', 'ADMIN') NOT NULL DEFAULT 'USER',
  verified            BOOLEAN      NOT NULL DEFAULT FALSE,
  bio                 VARCHAR(300),
  photo_path          VARCHAR(255),
  failed_login_count  INT          NOT NULL DEFAULT 0,
  first_failed_at	  DATETIME,
  locked_until        DATETIME,
  suspended_until     DATETIME,
  created_at          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT uq_users_email UNIQUE (email),
  CONSTRAINT chk_users_usc_email CHECK (email LIKE '%@usc.edu')
);

-- One active 6-digit code per user.
CREATE TABLE IF NOT EXISTS verification_codes (
  user_id       INT PRIMARY KEY,
  code          CHAR(6)  NOT NULL,
  expires_at    DATETIME NOT NULL,
  last_sent_at  DATETIME NOT NULL,
  CONSTRAINT fk_codes_user FOREIGN KEY (user_id) REFERENCES users (user_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS listings (
  listing_id          INT AUTO_INCREMENT PRIMARY KEY,
  seller_id           INT           NOT NULL,
  title               VARCHAR(80)   NOT NULL,
  category            VARCHAR(30)   NOT NULL,
  price               INT           NOT NULL,
  item_condition      VARCHAR(20)   NOT NULL,
  course_code         VARCHAR(20),
  pickup_spot         VARCHAR(60)   NOT NULL,
  description         VARCHAR(1000) NOT NULL,
  status              ENUM('AVAILABLE', 'PENDING', 'SOLD', 'INACTIVE', 'EXPIRED') NOT NULL DEFAULT 'AVAILABLE',
  buyer_id            INT,
  payment_proof_path  VARCHAR(255),
  deleted_by_admin    BOOLEAN  NOT NULL DEFAULT FALSE,
  version             INT      NOT NULL DEFAULT 1,
  created_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  last_activity_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT chk_listings_price CHECK (price BETWEEN 0 AND 10000),
  CONSTRAINT fk_listings_seller FOREIGN KEY (seller_id) REFERENCES users (user_id),
  CONSTRAINT fk_listings_buyer  FOREIGN KEY (buyer_id)  REFERENCES users (user_id),
  INDEX idx_listings_feed   (status, created_at),
  INDEX idx_listings_seller (seller_id),
  INDEX idx_listings_filter (category, price)
);

-- Up to 5 photos per listing, shown in sort_order.
CREATE TABLE IF NOT EXISTS listing_photos (
  photo_id    INT AUTO_INCREMENT PRIMARY KEY,
  listing_id  INT          NOT NULL,
  file_path   VARCHAR(255) NOT NULL,
  sort_order  TINYINT      NOT NULL,
  CONSTRAINT chk_photos_order CHECK (sort_order BETWEEN 1 AND 5),
  CONSTRAINT uq_photos_order UNIQUE (listing_id, sort_order),
  CONSTRAINT fk_photos_listing FOREIGN KEY (listing_id) REFERENCES listings (listing_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS saved_listings (
  user_id     INT      NOT NULL,
  listing_id  INT      NOT NULL,
  saved_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (user_id, listing_id),
  CONSTRAINT fk_saved_user    FOREIGN KEY (user_id)    REFERENCES users (user_id),
  CONSTRAINT fk_saved_listing FOREIGN KEY (listing_id) REFERENCES listings (listing_id)
);

-- One conversation per buyer per listing.
CREATE TABLE IF NOT EXISTS conversations (
  conversation_id  INT AUTO_INCREMENT PRIMARY KEY,
  listing_id       INT      NOT NULL,
  buyer_id         INT      NOT NULL,
  seller_id        INT      NOT NULL,
  created_at       DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  last_message_at  DATETIME,
  CONSTRAINT uq_conversations UNIQUE (listing_id, buyer_id),
  CONSTRAINT fk_conv_listing FOREIGN KEY (listing_id) REFERENCES listings (listing_id),
  CONSTRAINT fk_conv_buyer   FOREIGN KEY (buyer_id)   REFERENCES users (user_id),
  CONSTRAINT fk_conv_seller  FOREIGN KEY (seller_id)  REFERENCES users (user_id)
);

CREATE TABLE IF NOT EXISTS messages (
  message_id       INT AUTO_INCREMENT PRIMARY KEY,
  conversation_id  INT           NOT NULL,
  sender_id        INT           NOT NULL,
  body             VARCHAR(1000) NOT NULL,
  sent_at          DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  is_read          BOOLEAN       NOT NULL DEFAULT FALSE,
  CONSTRAINT fk_messages_conv   FOREIGN KEY (conversation_id) REFERENCES conversations (conversation_id),
  CONSTRAINT fk_messages_sender FOREIGN KEY (sender_id)       REFERENCES users (user_id),
  INDEX idx_messages_history (conversation_id, sent_at)
);

-- One review per sale (listing_id is unique).
CREATE TABLE IF NOT EXISTS reviews (
  review_id         INT AUTO_INCREMENT PRIMARY KEY,
  listing_id        INT      NOT NULL,
  reviewer_id       INT      NOT NULL,
  reviewed_user_id  INT      NOT NULL,
  stars             TINYINT  NOT NULL,
  comment           VARCHAR(500),
  anonymous         BOOLEAN  NOT NULL DEFAULT FALSE,
  deleted_by_admin  BOOLEAN  NOT NULL DEFAULT FALSE,
  created_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT uq_reviews_listing UNIQUE (listing_id),
  CONSTRAINT chk_reviews_stars CHECK (stars BETWEEN 1 AND 5),
  CONSTRAINT fk_reviews_listing  FOREIGN KEY (listing_id)       REFERENCES listings (listing_id),
  CONSTRAINT fk_reviews_reviewer FOREIGN KEY (reviewer_id)      REFERENCES users (user_id),
  CONSTRAINT fk_reviews_reviewed FOREIGN KEY (reviewed_user_id) REFERENCES users (user_id)
);

-- One report per user per target.
CREATE TABLE IF NOT EXISTS reports (
  report_id     INT AUTO_INCREMENT PRIMARY KEY,
  reporter_id   INT NOT NULL,
  target_type   ENUM('LISTING', 'USER') NOT NULL,
  target_id     INT NOT NULL,
  reason        ENUM('SCAM', 'PROHIBITED_ITEM', 'OFFENSIVE', 'OTHER') NOT NULL,
  comment       VARCHAR(300),
  status        ENUM('OPEN', 'RESOLVED') NOT NULL DEFAULT 'OPEN',
  handled_by    INT,
  action_taken  VARCHAR(30),
  created_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  resolved_at   DATETIME,
  CONSTRAINT uq_reports UNIQUE (reporter_id, target_type, target_id),
  CONSTRAINT fk_reports_reporter FOREIGN KEY (reporter_id) REFERENCES users (user_id),
  CONSTRAINT fk_reports_admin    FOREIGN KEY (handled_by)  REFERENCES users (user_id)
);

CREATE TABLE IF NOT EXISTS notifications (
  notification_id  INT AUTO_INCREMENT PRIMARY KEY,
  user_id          INT          NOT NULL,
  type             VARCHAR(30)  NOT NULL,
  listing_id       INT,
  text             VARCHAR(300) NOT NULL,
  link             VARCHAR(255),
  is_read          BOOLEAN      NOT NULL DEFAULT FALSE,
  created_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_notifications_user    FOREIGN KEY (user_id)    REFERENCES users (user_id),
  CONSTRAINT fk_notifications_listing FOREIGN KEY (listing_id) REFERENCES listings (listing_id),
  INDEX idx_notifications_recent (user_id, created_at)
);

-- Databases created before notifications had listing_id: add the column. Does nothing when it is already there.
SET @add_listing_id = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE notifications ADD COLUMN listing_id INT AFTER type, ADD CONSTRAINT fk_notifications_listing FOREIGN KEY (listing_id) REFERENCES listings (listing_id)',
  'DO 0') FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'notifications' AND column_name = 'listing_id');
PREPARE add_listing_id FROM @add_listing_id;
EXECUTE add_listing_id;
DEALLOCATE PREPARE add_listing_id;

-- Durable section 8 events. Reapply this file to an existing marketplace database.
CREATE TABLE IF NOT EXISTS listing_events (
  event_id BIGINT AUTO_INCREMENT PRIMARY KEY,
  listing_id INT NOT NULL,
  version INT NOT NULL,
  event_type ENUM('ListingCreated','ListingUpdated','ListingStatusChanged','BuyerReviewRequested') NOT NULL,
  recipient_id INT,
  delivered BOOLEAN NOT NULL DEFAULT FALSE,
  attempts INT NOT NULL DEFAULT 0,
  next_attempt_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uq_listing_event (listing_id, version, event_type),
  INDEX idx_listing_delivery (delivered,next_attempt_at),
  FOREIGN KEY (listing_id) REFERENCES listings(listing_id),
  FOREIGN KEY (recipient_id) REFERENCES users(user_id)
);

CREATE TABLE IF NOT EXISTS payment_proofs (
  file_id INT AUTO_INCREMENT PRIMARY KEY,
  listing_id INT NOT NULL UNIQUE,
  uploader_id INT NOT NULL,
  storage_key VARCHAR(255) NOT NULL UNIQUE,
  detected_type VARCHAR(40) NOT NULL,
  byte_size INT NOT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  FOREIGN KEY (listing_id) REFERENCES listings(listing_id),
  FOREIGN KEY (uploader_id) REFERENCES users(user_id)
);

-- Section 13: who removed a review, when, and why. Does nothing when the columns are already there.
SET @add_review_delete = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE reviews ADD COLUMN deleted_at DATETIME, ADD COLUMN deleted_by INT, ADD COLUMN delete_reason VARCHAR(300), ADD CONSTRAINT fk_reviews_deleted_by FOREIGN KEY (deleted_by) REFERENCES users (user_id)',
  'DO 0') FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'reviews' AND column_name = 'deleted_at');
PREPARE add_review_delete FROM @add_review_delete;
EXECUTE add_review_delete;
DEALLOCATE PREPARE add_review_delete;

-- Section 13: each user's running star total and review count, so a profile reads its rating without averaging.
SET @add_rating = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE users ADD COLUMN rating_sum INT NOT NULL DEFAULT 0, ADD COLUMN rating_count INT NOT NULL DEFAULT 0',
  'DO 0') FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'users' AND column_name = 'rating_sum');
PREPARE add_rating FROM @add_rating;
EXECUTE add_rating;
DEALLOCATE PREPARE add_rating;

-- Recount from the reviews, so reviews written before these columns existed are included. Safe to run again.
-- The WHERE names a key so MySQL Workbench's safe-update mode allows it.
UPDATE users u SET
  rating_sum   = (SELECT COALESCE(SUM(stars), 0) FROM reviews r WHERE r.reviewed_user_id = u.user_id AND r.deleted_by_admin = FALSE),
  rating_count = (SELECT COUNT(*) FROM reviews r WHERE r.reviewed_user_id = u.user_id AND r.deleted_by_admin = FALSE)
WHERE u.user_id > 0;
