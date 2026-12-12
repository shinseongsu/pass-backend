-- Social login identities (09-회원-가상계좌.md 4.1). A user is found only by (provider, provider_subject),
-- never by email, so a social account made with someone else's address cannot take over an existing user.
CREATE TABLE social_identity (
  id               CHAR(36)     NOT NULL,
  user_id          CHAR(36)     NOT NULL,
  provider         VARCHAR(16)  NOT NULL,   -- KAKAO, GOOGLE, NAVER, APPLE
  provider_subject VARCHAR(255) NOT NULL,   -- the ID token's sub
  linked_at        DATETIME(6)  NOT NULL,
  last_login_at    DATETIME(6)  NULL,
  created_at       DATETIME(6)  NOT NULL,
  updated_at       DATETIME(6)  NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_social_identity_subject (provider, provider_subject),
  UNIQUE KEY uk_social_identity_user (user_id, provider)
);
