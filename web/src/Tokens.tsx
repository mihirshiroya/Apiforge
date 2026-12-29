import { useState } from "react";
import type { request } from "./Workspace";
type Row = {
  version_id: string;
  calls: number;
  inputs: number;
  outputs: number;
  missing: number;
};
export function Tokens({
  tenant,
  send,
}: {
  tenant: string;
  send: typeof request;
}) {
  const [rows, set] = useState<Row[]>([]);
  const [state, show] = useState("");
  return (
    <details>
      <summary>AI token usage · last 30 days</summary>
      <button
        onClick={async () => {
          try {
            show("Loading…");
            const data = await send("/" + tenant + "/analytics/tokens");
            set(data);
            show(data.length ? "" : "No metered traffic yet.");
          } catch {
            show("Token totals unavailable.");
          }
        }}
      >
        Refresh token totals
      </button>
      <p role="status">{state}</p>
      {rows.map((r) => (
        <article key={r.version_id}>
          <div>
            <strong>
              {r.inputs} input · {r.outputs} output tokens
            </strong>
            <p>Version {r.version_id}</p>
            {r.calls} calls · {r.missing} without usable counts
          </div>
        </article>
      ))}
    </details>
  );
}
