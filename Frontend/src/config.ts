/**
 * The one switch.
 *
 * `false` points every call at the real API and signs in through GitHub OAuth.
 * `true` runs the whole interface on fixtures, which is how the UI gets demoed
 * with no backend, no database and no API keys.
 *
 * `data/api.ts` and `auth/AuthProvider.tsx` are the only files that branch on
 * it, so no component knows which mode it is in.
 */
export const USE_MOCKS = false;

/**
 * Screens whose backend does not exist yet.
 *
 * Empty now that test generation has landed. Kept because it is the right place
 * for the next half-built screen, and because deleting it would mean rebuilding
 * the same escape hatch the next time one exists.
 */
export const MOCK_UNIMPLEMENTED = {} as const;

/**
 * Stand-in credentials for fixture mode only. Shown on the login screen on
 * purpose: it is a demo gate, not a security boundary, and pretending otherwise
 * just wastes a reviewer's time. Live mode signs in through GitHub instead.
 */
export const MOCK_CREDENTIALS = {
  username: "admin",
  password: "analyser123",
} as const;

/** Simulated network latency, so loading states are real rather than theoretical. */
export const MOCK_LATENCY_MS = 450;
