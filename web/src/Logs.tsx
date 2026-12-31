import { Tokens } from "./Tokens";
import { useState } from "react";
import type { request } from "./Workspace";
type Log = {
  event_id: string;
  method: string;
  path_template: string;
  status: number;
  latency_ms: number;
  ts: number;
};
export function Logs({
  tenant,
  send,
}: {
  tenant: string;
  send: typeof request;
}) {
  const [logs, set] = useState<Log[]>([]);
  const [message, show] = useState("");
  return (
    <>
      <Tokens tenant={tenant} send={send} />
      <details id="logs">
        <summary>Request logs</summary>
        <form
          onSubmit={async (e) => {
            e.preventDefault();
            show("Loading…");
            const q = new URLSearchParams();
            new FormData(e.currentTarget).forEach((v, k) => {
              if (v) q.set(k, String(v));
            });
            try {
              const data = await send("/" + tenant + "/logs?" + q);
              set(data);
              show(data.length ? "" : "No matching requests.");
            } catch {
              show("Logs unavailable.");
            }
          }}
        >
          <input name="requestId" placeholder="Request ID" />
          <input name="subscription" placeholder="Subscription ID" />
          <input name="version" placeholder="Version ID" />
          <input
            name="status"
            type="number"
            min="100"
            max="599"
            placeholder="Status"
          />
          <button>Search logs</button>
        </form>
        <p role="status">{message}</p>
        {logs.map((log) => (
          <details key={log.event_id}>
            <summary>
              {new Date(log.ts).toLocaleString()} · {log.status} · {log.method}{" "}
              {log.path_template} · {log.latency_ms} ms
            </summary>
            <pre>{JSON.stringify(log, null, 2)}</pre>
          </details>
        ))}
      </details>
    </>
  );
}
