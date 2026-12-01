-- AI game recommendations: one generation state per user plus the ordered items of the last published result.
-- versao_desejada increases on every scheduling, so a slow answer for an older library version can never
-- overwrite a newer request. fingerprint_* identify the library contents (entry IDs + game IDs).
CREATE TABLE recomendacao_estado (
    usuario_id BIGINT PRIMARY KEY REFERENCES usuario(id) ON DELETE RESTRICT,
    status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING', 'PROCESSING', 'READY', 'FAILED', 'EMPTY')),
    versao_desejada BIGINT NOT NULL CHECK (versao_desejada >= 1),
    fingerprint_desejado VARCHAR(64) NOT NULL,
    fingerprint_gerado VARCHAR(64),
    gerado_em TIMESTAMPTZ,
    processamento_iniciado_em TIMESTAMPTZ,
    erro VARCHAR(255),
    atualizado_em TIMESTAMPTZ NOT NULL
);

-- jogo_id intentionally has no foreign key: deleting a game from the catalogue must not be blocked by an old
-- recommendation. Removed or already-acquired games are filtered when recommendations are read.
CREATE TABLE recomendacao_item (
    usuario_id BIGINT NOT NULL REFERENCES recomendacao_estado(usuario_id) ON DELETE RESTRICT,
    posicao SMALLINT NOT NULL CHECK (posicao BETWEEN 1 AND 5),
    jogo_id BIGINT NOT NULL,
    motivo TEXT NOT NULL CHECK (length(btrim(motivo)) > 0),
    PRIMARY KEY (usuario_id, posicao),
    CONSTRAINT uq_recomendacao_item_usuario_jogo UNIQUE (usuario_id, jogo_id)
);

CREATE INDEX idx_recomendacao_estado_pendente ON recomendacao_estado (atualizado_em) WHERE status = 'PENDING';
