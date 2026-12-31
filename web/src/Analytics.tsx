import { useEffect, useState } from "react";
import {
  LineChart,
  Line,
  XAxis,
  YAxis,
  Tooltip,
  Legend,
  ResponsiveContainer,
} from "recharts";
import type { request } from "./Workspace";
type Point = { label: string; requests: number; errors: number; ms: number[] };
export default function Analytics({
  tenant,
  send,
}: {
  tenant: string;
  send: typeof request;
}) {
  const [days, setDays] = useState("1");
  const [group, setGroup] = useState("TIME");
  const [rows, set] = useState<Point[]>([]);
  const [message, show] = useState("Loading…");
  const base = "/" + tenant + "/analytics/";
  useEffect(() => {
    let active = true;
    const refresh = () =>
      send(base + "timeseries?days=" + days + "&group=" + group)
        .then((data) => {
          if (active) {
            set(data);
            show(data.length ? "" : "No requests in this period.");
          }
        })
        .catch(() => {
          if (active) show("Analytics unavailable.");
        });
    void refresh();
    const interval = setInterval(refresh, 15000);
    return () => {
      active = false;
      clearInterval(interval);
    };
  }, [base, days, group, send]);
  async function download() {
    try {
      const url = URL.createObjectURL(
        new Blob([await send(base + "export?days=" + days)], {
          type: "text/csv",
        }),
      );
      const anchor = document.createElement("a");
      anchor.href = url;
      anchor.download = "traffic.csv";
      anchor.click();
      setTimeout(() => URL.revokeObjectURL(url), 5000);
    } catch {
      show("Export unavailable.");
    }
  }
  return (
    <>
      <h2 id="analytics">Usage analytics</h2>
      {rows.length > 0 && group === "TIME" && (
        <div className="totals">
          {["Requests", "Errors", "Success rate"].map((label, i) => {
            const requests = rows.reduce((n, r) => n + r.requests, 0),
              errors = rows.reduce((n, r) => n + r.errors, 0);
            return (
              <section key={label}>
                {label}
                <div className="stat">
                  {
                    [
                      requests.toLocaleString(),
                      errors.toLocaleString(),
                      requests
                        ? ((1 - errors / requests) * 100).toFixed(2) + "%"
                        : "—",
                    ][i]
                  }
                </div>
              </section>
            );
          })}
        </div>
      )}
      <select
        aria-label="Time period"
        value={days}
        onChange={(e) => setDays(e.target.value)}
      >
        {[1, 7, 30, 90].map((n) => (
          <option key={n} value={n}>
            Last {24 * n} hours
          </option>
        ))}
      </select>
      <select
        aria-label="Group by"
        value={group}
        onChange={(e) => setGroup(e.target.value)}
      >
        <option value="TIME">Traffic</option>
        <option value="VERSION">Top versions</option>
        <option value="CONSUMER">Top subscriptions</option>
      </select>
      <button onClick={download}>Export time series</button>
      {message ? (
        <p>{message}</p>
      ) : group === "TIME" ? (
        <ResponsiveContainer width="100%" height={300}>
          <LineChart data={rows.map((r) => ({ ...r, p95: r.ms[1] }))}>
            <XAxis dataKey="label" minTickGap={50} />
            <YAxis />
            <YAxis yAxisId="ms" orientation="right" />
            <Tooltip contentStyle={{ background: "var(--surface)" }} />
            <Legend />
            <Line dataKey="requests" stroke="#ef801d" dot={rows.length === 1} />
            <Line dataKey="errors" stroke="#df504f" dot={rows.length === 1} />
            <Line
              yAxisId="ms"
              name="p95 (ms)"
              dataKey="p95"
              stroke="#469fdc"
              dot={rows.length === 1}
            />
          </LineChart>
        </ResponsiveContainer>
      ) : (
        rows.map((r) => (
          <article key={r.label}>
            <code>{r.label}</code> {r.requests} requests · {r.errors} errors ·{" "}
            {Math.round(r.ms[1])} ms p95
          </article>
        ))
      )}
    </>
  );
}
