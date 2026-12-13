-- ZhaJinHua backend schema (MySQL 8)
CREATE TABLE IF NOT EXISTS games (
    id          VARCHAR(32)  NOT NULL PRIMARY KEY,
    config_json JSON         NOT NULL,
    hero_seat   INT          NOT NULL,
    seed        BIGINT       NOT NULL,
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS game_actions (
    id         BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    game_id    VARCHAR(32)  NOT NULL,
    seq        INT          NOT NULL,
    action     VARCHAR(16)  NOT NULL,
    created_at TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_game_seq (game_id, seq)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
