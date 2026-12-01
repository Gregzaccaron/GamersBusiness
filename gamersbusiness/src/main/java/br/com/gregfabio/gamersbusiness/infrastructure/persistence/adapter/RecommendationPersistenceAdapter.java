package br.com.gregfabio.gamersbusiness.infrastructure.persistence.adapter;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import br.com.gregfabio.gamersbusiness.application.port.RecommendationRepositoryPort;
import br.com.gregfabio.gamersbusiness.domain.model.recommendation.GenerationClaim;
import br.com.gregfabio.gamersbusiness.domain.model.recommendation.RecommendationItem;
import br.com.gregfabio.gamersbusiness.domain.model.recommendation.RecommendationState;
import br.com.gregfabio.gamersbusiness.domain.model.recommendation.RecommendationStatus;

/**
 * Plain SQL keeps the queue operations atomic (claim with SKIP LOCKED, conditional publish by version)
 * without loading entities. Callers provide the surrounding transaction.
 */
@Repository
public class RecommendationPersistenceAdapter implements RecommendationRepositoryPort {
    private static final int MAX_ERROR_LENGTH = 255;

    private final JdbcTemplate jdbc;

    public RecommendationPersistenceAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<RecommendationState> findState(long userId) {
        return jdbc.query("""
                SELECT usuario_id, status, versao_desejada, fingerprint_desejado, fingerprint_gerado,
                       gerado_em, erro, atualizado_em
                FROM recomendacao_estado WHERE usuario_id = ?
                """, RecommendationPersistenceAdapter::toState, userId).stream().findFirst();
    }

    @Override
    public List<RecommendationItem> findItems(long userId) {
        return jdbc.query(
                "SELECT jogo_id, motivo FROM recomendacao_item WHERE usuario_id = ? ORDER BY posicao",
                (rs, row) -> new RecommendationItem(rs.getLong("jogo_id"), rs.getString("motivo")),
                userId);
    }

    @Override
    public boolean requestGeneration(long userId, String fingerprint, Instant now) {
        return jdbc.update("""
                INSERT INTO recomendacao_estado
                    (usuario_id, status, versao_desejada, fingerprint_desejado, atualizado_em)
                VALUES (?, 'PENDING', 1, ?, ?)
                ON CONFLICT (usuario_id) DO UPDATE SET
                    status = 'PENDING',
                    versao_desejada = recomendacao_estado.versao_desejada + 1,
                    fingerprint_desejado = EXCLUDED.fingerprint_desejado,
                    processamento_iniciado_em = NULL,
                    erro = NULL,
                    atualizado_em = EXCLUDED.atualizado_em
                WHERE recomendacao_estado.fingerprint_desejado <> EXCLUDED.fingerprint_desejado
                """, userId, fingerprint, Timestamp.from(now)) > 0;
    }

    @Override
    public boolean requeue(long userId, Instant now) {
        return jdbc.update("""
                UPDATE recomendacao_estado
                SET status = 'PENDING', versao_desejada = versao_desejada + 1,
                    processamento_iniciado_em = NULL, erro = NULL, atualizado_em = ?
                WHERE usuario_id = ? AND status IN ('FAILED', 'EMPTY')
                """, Timestamp.from(now), userId) > 0;
    }

    @Override
    public void markEmpty(long userId, String fingerprint, Instant now) {
        jdbc.update("""
                INSERT INTO recomendacao_estado
                    (usuario_id, status, versao_desejada, fingerprint_desejado, fingerprint_gerado, atualizado_em)
                VALUES (?, 'EMPTY', 1, ?, ?, ?)
                ON CONFLICT (usuario_id) DO UPDATE SET
                    status = 'EMPTY',
                    versao_desejada = recomendacao_estado.versao_desejada + 1,
                    fingerprint_desejado = EXCLUDED.fingerprint_desejado,
                    fingerprint_gerado = EXCLUDED.fingerprint_gerado,
                    processamento_iniciado_em = NULL,
                    erro = NULL,
                    atualizado_em = EXCLUDED.atualizado_em
                """, userId, fingerprint, fingerprint, Timestamp.from(now));
        jdbc.update("DELETE FROM recomendacao_item WHERE usuario_id = ?", userId);
    }

    @Override
    public List<GenerationClaim> claimPending(int limit, Instant now) {
        return jdbc.query("""
                UPDATE recomendacao_estado
                SET status = 'PROCESSING', processamento_iniciado_em = ?, atualizado_em = ?
                WHERE usuario_id IN (
                    SELECT usuario_id FROM recomendacao_estado
                    WHERE status = 'PENDING'
                    ORDER BY atualizado_em, usuario_id
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED)
                RETURNING usuario_id, versao_desejada
                """, (rs, row) -> new GenerationClaim(rs.getLong("usuario_id"), rs.getLong("versao_desejada")),
                Timestamp.from(now), Timestamp.from(now), limit);
    }

    @Override
    public int resetInterrupted(Instant now) {
        return jdbc.update("""
                UPDATE recomendacao_estado
                SET status = 'PENDING', processamento_iniciado_em = NULL, atualizado_em = ?
                WHERE status = 'PROCESSING'
                """, Timestamp.from(now));
    }

    @Override
    public int resetStale(Instant startedBefore, Instant now) {
        return jdbc.update("""
                UPDATE recomendacao_estado
                SET status = 'PENDING', processamento_iniciado_em = NULL, atualizado_em = ?
                WHERE status = 'PROCESSING' AND processamento_iniciado_em < ?
                """, Timestamp.from(now), Timestamp.from(startedBefore));
    }

    @Override
    public boolean publish(GenerationClaim claim, String fingerprint, List<RecommendationItem> items, Instant now) {
        if (!lockIfCurrent(claim)) {
            return false;
        }
        jdbc.update("DELETE FROM recomendacao_item WHERE usuario_id = ?", claim.userId());
        for (int index = 0; index < items.size(); index++) {
            RecommendationItem item = items.get(index);
            jdbc.update("INSERT INTO recomendacao_item (usuario_id, posicao, jogo_id, motivo) VALUES (?, ?, ?, ?)",
                    claim.userId(), index + 1, item.gameId(), item.reason());
        }
        jdbc.update("""
                UPDATE recomendacao_estado
                SET status = 'READY', fingerprint_gerado = ?, gerado_em = ?, processamento_iniciado_em = NULL,
                    erro = NULL, atualizado_em = ?
                WHERE usuario_id = ?
                """, fingerprint, Timestamp.from(now), Timestamp.from(now), claim.userId());
        return true;
    }

    @Override
    public boolean markFailed(GenerationClaim claim, String userSafeMessage, Instant now) {
        String message = userSafeMessage == null || userSafeMessage.isBlank()
                ? "Não foi possível gerar as recomendações."
                : userSafeMessage.length() > MAX_ERROR_LENGTH ? userSafeMessage.substring(0, MAX_ERROR_LENGTH) : userSafeMessage;
        return jdbc.update("""
                UPDATE recomendacao_estado
                SET status = 'FAILED', erro = ?, processamento_iniciado_em = NULL, atualizado_em = ?
                WHERE usuario_id = ? AND versao_desejada = ? AND status = 'PROCESSING'
                """, message, Timestamp.from(now), claim.userId(), claim.version()) > 0;
    }

    @Override
    public boolean markEmpty(GenerationClaim claim, String fingerprint, Instant now) {
        if (!lockIfCurrent(claim)) {
            return false;
        }
        jdbc.update("DELETE FROM recomendacao_item WHERE usuario_id = ?", claim.userId());
        jdbc.update("""
                UPDATE recomendacao_estado
                SET status = 'EMPTY', fingerprint_gerado = ?, processamento_iniciado_em = NULL, erro = NULL,
                    atualizado_em = ?
                WHERE usuario_id = ?
                """, fingerprint, Timestamp.from(now), claim.userId());
        return true;
    }

    @Override
    public void deleteByUserId(long userId) {
        jdbc.update("DELETE FROM recomendacao_item WHERE usuario_id = ?", userId);
        jdbc.update("DELETE FROM recomendacao_estado WHERE usuario_id = ?", userId);
    }

    /** Row lock + version check: a newer request (acquisition) makes an older answer obsolete. */
    private boolean lockIfCurrent(GenerationClaim claim) {
        List<Long> current = jdbc.query(
                "SELECT versao_desejada FROM recomendacao_estado WHERE usuario_id = ? AND status = 'PROCESSING' FOR UPDATE",
                (rs, row) -> rs.getLong(1), claim.userId());
        return current.size() == 1 && current.get(0) == claim.version();
    }

    private static RecommendationState toState(ResultSet rs, int row) throws SQLException {
        return new RecommendationState(
                rs.getLong("usuario_id"),
                RecommendationStatus.valueOf(rs.getString("status")),
                rs.getLong("versao_desejada"),
                rs.getString("fingerprint_desejado"),
                rs.getString("fingerprint_gerado"),
                instant(rs.getTimestamp("gerado_em")),
                rs.getString("erro"),
                instant(rs.getTimestamp("atualizado_em")));
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
