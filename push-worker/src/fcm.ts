// BP: FCM HTTP v1 sends. Mostly DATA messages so
// MashyMessagingService decides what to show (and can silently
// drop an out-of-range Walk Now). Chat token alerts additionally
// carry a generic notification payload (no sender name, no text):
// data-only HIGH messages still failed to surface on the
// recipient phone (Samsung background restrictions), while a
// notification payload is displayed by the system even when the
// app is killed. Block is already checked server-side before
// this send; the data payload still rides along so a foreground
// app routes through MashyMessagingService as before.
import { CONFIG } from "./config";

export interface FcmResult {
  ok: boolean;
  status: number;
  /** FCM error code when present, e.g. UNREGISTERED (stale token). */
  errorCode: string;
}

export async function sendDataMessage(
  target: { topic: string } | { token: string },
  data: Record<string, string>,
  highPriority: boolean,
  accessToken: string,
  fetchFn: typeof fetch = fetch,
  // Seconds FCM may hold the message for an offline phone. Without
  // this the FCM default is 4 WEEKS: a Walk Now alert for a request
  // that expired 30 minutes after creation could land days later.
  ttlSeconds: number = 3600,
  // While the phone is offline, only the newest message per
  // collapse key is kept (one queued alert per request).
  collapseKey?: string,
  notification?: { title: string; body: string; tag: string },
): Promise<FcmResult> {
  const url =
    `https://fcm.googleapis.com/v1/projects/${CONFIG.projectId}/messages:send`;
  const response = await fetchFn(url, {
    method: "POST",
    headers: {
      authorization: `Bearer ${accessToken}`,
      "content-type": "application/json",
    },
    body: JSON.stringify({
      message: {
        ...target,
        data,
        android: {
          priority: highPriority ? "HIGH" : "NORMAL",
          ttl: `${Math.max(0, Math.floor(ttlSeconds))}s`,
          ...(collapseKey ? { collapse_key: collapseKey } : {}),
          ...(notification
            ? {
                notification: {
                  title: notification.title,
                  body: notification.body,
                  icon: "ic_notification",
                  tag: notification.tag,
                  channel_id: "mashy_alerts",
                },
              }
            : {}),
        },
      },
    }),
  });
  let errorCode = "";
  if (!response.ok) {
    try {
      const body = (await response.json()) as {
        error?: { details?: Array<{ errorCode?: string }> };
      };
      errorCode = body.error?.details?.find((d) => d.errorCode)?.errorCode ?? "";
    } catch {
      errorCode = "";
    }
    // UNREGISTERED = the recipient's token is stale. Logged by the
    // caller, never deleted here: the service account is read-only
    // by design, and the phone rewrites its token on rotation.
  }
  return { ok: response.ok, status: response.status, errorCode };
}
