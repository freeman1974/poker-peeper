-- Peeper user activity schema (MySQL 8)
-- Auto-created by the server on startup when the database user has DDL rights;
-- otherwise apply this file manually.
CREATE TABLE IF NOT EXISTS user_logins (
    id        BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    username  VARCHAR(32)  NOT NULL,
    login_at  DATETIME     NOT NULL,
    logout_at DATETIME     NULL,
    last_seen DATETIME     NOT NULL,
    KEY idx_user_logins_user (username, login_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS game_plays (
    id         BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    username   VARCHAR(32)  NOT NULL,
    game       VARCHAR(32)  NOT NULL,
    started_at DATETIME     NOT NULL,
    ended_at   DATETIME     NULL,
    KEY idx_game_plays_user (username, game, started_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
