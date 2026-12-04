package com.ruanzhu.doorhandle.framework.persistence.content;

import java.time.LocalDateTime;
import java.util.Objects;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Storage protocol shared by content owners. Authorization remains in the domain service.
 * Create the identity without a version pointer, insert immutable revisions, then advance
 * the pointer within the same database transaction. No JSON-shaped generic row writer exists.
 */
public final class JdbcContentStore {
    private final JdbcTemplate jdbc;

    public JdbcContentStore(JdbcTemplate jdbc) { this.jdbc=Objects.requireNonNull(jdbc); }

    public record AssetDraft(String assetId, ContentKind kind, Long ownerUserId, String title,
                             String filename, String visibility, String requiredRole,
                             String identityKey, LocalDateTime createdAt) { }

    public void prepare(AssetDraft draft) {
        transaction();
        Objects.requireNonNull(draft.kind());
        if(draft.assetId()==null||draft.assetId().isBlank()||draft.assetId().length()>128)
            throw new IllegalArgumentException("Content identity is required");
        jdbc.update("INSERT INTO content_asset(asset_id,asset_kind,owner_user_id,title,filename,visibility,required_role,identity_key,lifecycle,current_version,revision,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,'PREPARING',NULL,1,?,?)",
                draft.assetId(),draft.kind().name(),draft.ownerUserId(),draft.title(),draft.filename(),
                draft.visibility(),draft.requiredRole(),draft.identityKey(),draft.createdAt(),draft.createdAt());
    }

    private void transaction() {
        if(!TransactionSynchronizationManager.isActualTransactionActive()||jdbc.getDataSource()==null
                ||!TransactionSynchronizationManager.hasResource(jdbc.getDataSource())
                ||!Boolean.FALSE.equals(jdbc.execute((ConnectionCallback<Boolean>) connection->connection.getAutoCommit())))
            throw new IllegalStateException("Content writes require the caller's transaction on this JDBC data source");
    }
}
