import { useState } from "react";
import type { request } from "./Workspace";

type Spike = {
  key_id: string;
  calls: number;
  limited: number;
  errors: number;
  average: number;
  deviation: number;
};
type Report = { endMs: number; rows: Spike[] };
type Evidence = {
  event_id: string;
  request_id: string;
  method: string;
  path_template: string;
  status: number;
  ts: number;
};

function Finding({
  row,
  endMs,
  base,
  send,
}: {
  row: Spike;
  endMs: number;
  base: string;
  send: typeof request;
}) {
  const [logs, setLogs] = useState<Evidence[]>([]);
  const [status, show] = useState("");
  async function inspect() {
    show("Loading requests…");
    try {
      const records = await send(
        base + "/logs?keyId=" + row.key_id + "&endMs=" + endMs,
      );
      setLogs(records);
      show(
        records.length
          ? "Latest " + records.length + " matching requests"
          : "No retained requests.",
      );
    } catch {
      show("Could not load the requests.");
    }
  }
  return (
    <article className="finding">
      <div>
        <strong>{row.calls} requests in five minutes</strong>
        <p>
          Key ID <code>{row.key_id}</code>
        </p>
        <p>
          {row.average === 0
            ? "No traffic in the preceding hour"
            : "Average " +
              row.average +
              " per window · standard deviation " +
              row.deviation}
        </p>
        <p>
          {row.limited} rate limited · {row.errors} server errors
        </p>
        <button onClick={inspect}>Inspect requests</button>
        <p role="status">{status}</p>
        {logs.map((e) => (
          <details key={e.event_id}>
            <summary>
              {new Date(e.ts).toLocaleTimeString()} · {e.method}{" "}
              {e.path_template} · {e.status}
            </summary>
            <code>{e.request_id}</code>
          </details>
        ))}
      </div>
    </article>
  );
}
export function Spikes({
  tenant,
  send,
}: {
  tenant: string;
  send: typeof request;
}) {
  const [report, set] = useState<Report>();
  const [busy, wait] = useState(false);
  const [error, show] = useState("");
  const base = "/" + tenant;
  return (
    <details>
      <summary>Unusual key traffic</summary>
      <p>
        Compare the last five minutes with the preceding twelve five-minute
        windows. A spike must meet both thresholds and exceed the average by
        more than three standard deviations. A key with no history is checked
        against the minimum alone.
      </p>
      <form
        onSubmit={async (e) => {
          e.preventDefault();
          const data = new FormData(e.currentTarget);
          wait(true);
          set(undefined);
          show("");
          try {
            set(
              await send(
                base +
                  "/analytics/anomalies?minimum=" +
                  data.get("minimum") +
                  "&factor=" +
                  data.get("factor"),
              ),
            );
          } catch {
            show("Traffic analysis unavailable.");
          } finally {
            wait(false);
          }
        }}
      >
        <label>
          Minimum requests
          <input
            name="minimum"
            type="number"
            required
            min="5"
            max="1000000"
            defaultValue="50"
          />
        </label>
        <label>
          Multiple of average
          <input
            name="factor"
            type="number"
            required
            min="2"
            max="20"
            defaultValue="3"
          />
        </label>
        <button disabled={busy}>Check for spikes</button>
      </form>
      <p role="status">
        {busy
          ? "Checking traffic…"
          : error ||
            (report &&
              (report.rows.length
                ? report.rows.length + " flagged keys"
                : "No unusual traffic") +
                " · Window ending " +
                new Date(report.endMs).toLocaleString())}
      </p>
      {report?.rows.map((row) => (
        <Finding
          key={row.key_id}
          base={base}
          endMs={report.endMs}
          row={row}
          send={send}
        />
      ))}
    </details>
  );
}
