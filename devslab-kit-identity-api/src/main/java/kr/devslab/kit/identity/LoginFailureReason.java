package kr.devslab.kit.identity;

public enum LoginFailureReason {
    UNKNOWN_USER,
    BAD_CREDENTIALS,
    ACCOUNT_LOCKED,
    ACCOUNT_DISABLED,
    PENDING_VERIFICATION,
    /** The account's tenant exists but is suspended or archived, so nobody in it may sign in. */
    TENANT_NOT_ACTIVE
}
