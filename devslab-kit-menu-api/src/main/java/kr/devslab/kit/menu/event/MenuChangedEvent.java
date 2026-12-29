package kr.devslab.kit.menu.event;

/**
 * Published when a menu item is created, changed or deleted, so cached menu trees can be
 * dropped.
 *
 * @param tenantId the tenant whose menu changed, or {@code null} when not known
 */
public record MenuChangedEvent(String tenantId) {
}
