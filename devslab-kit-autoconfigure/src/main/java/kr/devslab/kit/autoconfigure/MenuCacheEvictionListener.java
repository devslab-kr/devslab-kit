package kr.devslab.kit.autoconfigure;

import kr.devslab.kit.access.event.AccessGrantsChangedEvent;
import kr.devslab.kit.identity.event.UserAccountDeletedEvent;
import kr.devslab.kit.menu.MenuProvider;
import kr.devslab.kit.menu.core.service.CachingMenuProvider;
import kr.devslab.kit.menu.event.MenuChangedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Drops every cached menu tree when something it was computed from changes: a menu item, a
 * role or permission, a grant, a role assignment, group membership, or a user being deleted.
 *
 * <p>The whole cache is cleared rather than single entries: one grant change can affect any
 * number of users, and working out which would cost more than recomputing their trees on the
 * next read.
 *
 * <p>Runs after the changing transaction commits, so a concurrent request cannot refill the
 * cache from the state that is about to be replaced; when there is no transaction it runs at
 * once. The cache is cleared <strong>once per transaction</strong>, however many changes the
 * transaction made: a config import or a first bootstrap makes one grant after another, and
 * with the Redis cache every clear is a key scan. A transaction that rolls back clears
 * nothing. With the in-memory cache this clears the node that made the change only; other
 * nodes keep their entries until they expire, which is why a multi-node deployment should use
 * the shared Redis cache.
 *
 * <p>A menu read that began before the commit can still store the tree it built from the old
 * state after the clear; that entry lasts until the next change or until it expires.
 */
public class MenuCacheEvictionListener {

    private final CachingMenuProvider menuProvider;

    /**
     * @param menuProvider the active provider; when it is not the kit's caching one there is
     *                     nothing to evict and every handler is a no-op
     */
    public MenuCacheEvictionListener(MenuProvider menuProvider) {
        this.menuProvider = menuProvider instanceof CachingMenuProvider caching ? caching : null;
    }

    @EventListener
    public void onGrantsChanged(AccessGrantsChangedEvent event) {
        clearAllOnceAfterCommit();
    }

    @EventListener
    public void onMenuChanged(MenuChangedEvent event) {
        clearAllOnceAfterCommit();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onUserDeleted(UserAccountDeletedEvent event) {
        if (menuProvider != null) {
            menuProvider.invalidate(event.userId().value());
        }
    }

    private void clearAllOnceAfterCommit() {
        if (menuProvider == null) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()
                || !TransactionSynchronizationManager.isActualTransactionActive()) {
            menuProvider.invalidateAll();
            return;
        }
        // The marker is bound to the current transaction: a second change in the same
        // transaction finds it and has nothing more to schedule.
        if (TransactionSynchronizationManager.hasResource(this)) {
            return;
        }
        ClearOnCommit scheduled = new ClearOnCommit();
        TransactionSynchronizationManager.bindResource(this, scheduled);
        TransactionSynchronizationManager.registerSynchronization(scheduled);
    }

    private final class ClearOnCommit implements TransactionSynchronization {

        /** A transaction started while this one is suspended must schedule its own clear. */
        @Override
        public void suspend() {
            TransactionSynchronizationManager.unbindResourceIfPossible(MenuCacheEvictionListener.this);
        }

        @Override
        public void resume() {
            TransactionSynchronizationManager.bindResource(MenuCacheEvictionListener.this, this);
        }

        /**
         * In {@code afterCompletion}, not {@code afterCommit}: a failure here (the cache
         * backend being down) is logged by the transaction infrastructure and does not turn
         * a change that has already been committed into an error for its caller.
         */
        @Override
        public void afterCompletion(int status) {
            TransactionSynchronizationManager.unbindResourceIfPossible(MenuCacheEvictionListener.this);
            if (status == STATUS_COMMITTED) {
                menuProvider.invalidateAll();
            }
        }
    }
}
