// BP: every tunable limit lives here so Mahmoud can change abuse
// limits without touching logic. Windows are UTC buckets (hour /
// day / minute floors), which is close enough for abuse control and
// needs no timezone state in the Durable Object.
export const CONFIG = {
  projectId: "mashy1",
  // Firebase ID-token verification (Google securetoken).
  jwksUrl:
    "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com",
  issuer: "https://securetoken.google.com/mashy1",
  audience: "mashy1",
  // Small clock allowance for exp/iat, seconds.
  tokenClockSkewSeconds: 60,
  // Google OAuth (service account JWT bearer). Least privilege is
  // enforced by the two IAM roles on the account itself (see
  // README): Cloud Datastore Viewer makes Firestore reads
  // read-only at the IAM layer even though the datastore OAuth
  // scope itself is not read-only; the messaging scope sends FCM.
  oauthScopes: [
    "https://www.googleapis.com/auth/datastore",
    "https://www.googleapis.com/auth/firebase.messaging",
  ],
  oauthTokenUrl: "https://oauth2.googleapis.com/token",
  // Refresh the cached access token this long before it expires.
  oauthRefreshMarginSeconds: 300,
  // Rate limits per uid (Claude plan 4-B table).
  limits: {
    requestCreatedPerHour: 3,
    requestCreatedPerDay: 10,
    requestAcceptedPerDay: 20,
    messagePerMinutePerRequest: 30,
    messagePerDay: 500,
    friendAddedPerDay: 20,
    requestEndedPerDay: 50,
    // Overall /notify attempts per uid, counted BEFORE any
    // Firestore read: without this, one valid account could burn
    // the Spark Firestore read quota with unlimited 403 spam
    // (wrong ids) that never reaches the event limits above.
    // Generous vs the legit ceiling (530 events/day, x2 retries).
    attemptsPerMinute: 120,
    attemptsPerDay: 2000,
  },
  // How long a dedupe claim is remembered. Long enough that a
  // client retry (or a replayed event) never double-sends; the
  // underlying request/message is stale long before this.
  dedupeTtlSeconds: 7 * 24 * 60 * 60,
  // Walk Now ranges the app offers (Constants.WALK_NOW_RANGES).
  // Anything else in Firestore is clamped into this set's bounds
  // before it can fan out to topics.
  walkNowRangeKm: { min: 1, max: 5 },
} as const;

export type EventType =
  | "request_created"
  | "request_accepted"
  | "message_sent"
  | "direct_message_sent"
  | "friend_added"
  | "request_ended";
