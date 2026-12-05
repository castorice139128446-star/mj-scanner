package org.campusscan.preview;

record UjingResolveResult(Outcome outcome, String landingUrl, String message) {
    enum Outcome { AUTH_EXPIRED, DIRECT_LANDING, FALLBACK }

    static UjingResolveResult authExpired() {
        return new UjingResolveResult(Outcome.AUTH_EXPIRED, null, null);
    }

    static UjingResolveResult directLanding(String url) {
        return new UjingResolveResult(Outcome.DIRECT_LANDING, url, null);
    }

    static UjingResolveResult fallback(String message) {
        return new UjingResolveResult(Outcome.FALLBACK, null, message);
    }
}
