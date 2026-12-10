package top.hcode.hoj.remote;

/** Safe categories only: no raw body, cookie, URL token, source code or transport exception. */
public final class RemoteSourceFailure extends RuntimeException {
    public enum Kind { AUTH_REQUIRED, SUBMIT_AUTH_REFUSED, CHALLENGE, FORMAT_CHANGED, UNAVAILABLE, LANGUAGE_CHANGED, AMBIGUOUS_RESULT,
        BROWSER_VERIFICATION_REQUIRED }
    public enum FormIssue {
        FORM_MISSING, ACTION_MISMATCH, MULTIPLE_FORMS, TASK_MISSING, LANGUAGE_SELECTOR_COUNT,
        INVALID_LANGUAGE_OPTION, INVALID_HIDDEN_FIELD, CSRF_MISSING, UNSUPPORTED_ENCODING
    }

    public final Kind kind;
    public final FormIssue formIssue;

    public RemoteSourceFailure(Kind kind) { this(kind, null); }

    RemoteSourceFailure(FormIssue formIssue) { this(Kind.FORMAT_CHANGED, formIssue); }

    private RemoteSourceFailure(Kind kind, FormIssue formIssue) {
        super(kind.name());
        this.kind = kind;
        this.formIssue = formIssue;
    }
}
