import { useState } from "react";
import { Link } from "react-router-dom";
import {
  ArrowRight,
  Clock3,
  Boxes,
  Cable,
  ShieldCheck,
  CalendarDays,
  Plus,
  Activity,
  KeyRound,
  Database,
  Radio,
  Globe,
  Waypoints,
} from "lucide-react";

const colors = ["#f68a28", "#55b2eb", "#25bc79", "#8156ed"];
const protocols = ["REST", "gRPC", "WebSocket", "SSE"];
const counts = [14, 9, 6, 3];
const days = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];
const series = [
  [52, 69, 89, 57, 45, 63, 41],
  [31, 55, 38, 74, 49, 34, 62],
  [76, 47, 55, 85, 61, 42, 36],
];
function Tabs({
  items,
  value,
  set,
}: {
  items: string[];
  value: number;
  set: (n: number) => void;
}) {
  return (
    <div className="tabs">
      {items.map((item, i) => (
        <button key={item} aria-pressed={value === i} onClick={() => set(i)}>
          {i === 0 && <Clock3 size={13} />}
          {item}
        </button>
      ))}
    </div>
  );
}
function Week() {
  return (
    <div className="week">
      {days.map((d) => (
        <span key={d}>{d}</span>
      ))}
    </div>
  );
}
function Meter({ values }: { values: number[] }) {
  return (
    <div className="meter">
      {values.map((n, i) => (
        <i key={i} style={{ flex: n, background: colors[i] }} />
      ))}
    </div>
  );
}
export function Overview() {
  const [metric, setMetric] = useState(0),
    [traffic, setTraffic] = useState(0),
    [week, setWeek] = useState(0);
  const bars = series[(metric + week) % 3];
  const line = series[week + 1].map((n) =>
    Math.round(n * [1, 0.82, 0.06][traffic]),
  );
  const total = line.reduce((a, b) => a + b, 0);
  const units = ["ms", "ms", "%"];
  return (
    <div className="overview">
      <div className="intro">
        <div>
          <h1>Gateway overview</h1>
          <p>API performance and availability · Sample workspace</p>
        </div>
        <div className="actions">
          <label className="period">
            <CalendarDays />
            <select
              aria-label="Sample week"
              value={week}
              onChange={(e) => setWeek(+e.target.value)}
            >
              <option value="0">This week</option>
              <option value="1">Last week</option>
            </select>
          </label>
          <Link className="primary" to="/workspace#registry">
            <Plus /> Register API
          </Link>
        </div>
      </div>
      <div className="dashboard">
        <div>
          <section>
            <h3>Gateway performance</h3>
            <div className="stat">
              {(
                bars.reduce((a, b) => a + b, 0) /
                7 /
                (metric === 2 ? 10 : 1)
              ).toFixed(1)}
              {units[metric]} <small>Daily average</small>
            </div>
            <Tabs
              items={["Latency", "Upstream", "Errors"]}
              value={metric}
              set={setMetric}
            />
            <div className="plot">
              <div className="axis">
                {[100, 75, 50, 25, 0].map((n) => (
                  <span key={n}>
                    {metric === 2 ? n / 10 : n}
                    {units[metric]}
                  </span>
                ))}
              </div>
              <div className="bars">
                {bars.map((v, i) => (
                  <i
                    key={i}
                    style={{ height: v + "%" }}
                    title={
                      days[i] +
                      " " +
                      (metric === 2 ? v / 10 : v) +
                      units[metric]
                    }
                  />
                ))}
                <div className="target">
                  <span>{metric === 2 ? "5%" : "50ms"} target</span>
                </div>
              </div>
              <Week />
            </div>
          </section>
          <section>
            <h3>
              <ShieldCheck /> Reliability
            </h3>
            {["Gateway uptime", "Request success", "Cache hit rate"].map(
              (s, i) => (
                <div className="row" key={s}>
                  <div>
                    {s}
                    <small>
                      {
                        [
                          "Available time",
                          "Successful responses",
                          "Served from cache",
                        ][i]
                      }
                    </small>
                  </div>
                  <b>
                    {[
                      99.99,
                      100 - series[(2 + week) % 3].reduce((a, b) => a + b) / 70,
                      82,
                    ][i].toFixed(2)}
                    %
                  </b>
                </div>
              ),
            )}
          </section>
          <section>
            <h3>
              Priority review{" "}
              <Link to="/workspace#logs">
                Logs <ArrowRight />
              </Link>
            </h3>
            {["Payments", "Inventory", "Identity"].map((s, i) => {
              const Icon = [Database, Boxes, KeyRound][i];
              return (
                <Link
                  className="row"
                  key={s}
                  to={
                    [
                      "/workspace#logs",
                      "/workspace#registry",
                      "/workspace#keys",
                    ][i]
                  }
                >
                  <Icon />
                  <div>
                    {s} API
                    <small>
                      {["High latency", "Draft version", "Key rotation"][i]}
                    </small>
                  </div>
                  <em>{["Inspect", "Review", "Manage"][i]}</em>
                </Link>
              );
            })}
          </section>
        </div>
        <div>
          <section>
            <h3>API coverage</h3>
            <div className="stat">
              32 <small>Registered APIs</small>
            </div>
            <Meter values={counts} />
            <div className="legend">
              {protocols.map((s, i) => (
                <span key={s}>
                  <i style={{ background: colors[i] }} />
                  {s}
                </span>
              ))}
            </div>
            <div className="row muted">
              <span>Resource</span>
              <span>Active</span>
              <span>Status</span>
            </div>
            {["Versions", "Endpoints", "Subscriptions"].map((s, i) => {
              const Icon = [Waypoints, Cable, Globe][i];
              return (
                <div key={s} className="row">
                  <Icon />
                  <div>{s}</div>
                  <span>{["38 of 42", "142 of 154", "64 of 66"][i]}</span>
                  <small>● {[4, 12, 2][i]} idle</small>
                </div>
              );
            })}
            <Link className="wide" to="/workspace#registry">
              View API registry <ArrowRight />
            </Link>
          </section>
          <section>
            <h3>
              Request activity{" "}
              <Link to="/workspace#analytics">
                View all <ArrowRight />
              </Link>
            </h3>
            <div className="stat">
              {total.toLocaleString()}k{" "}
              <small>{["Requests", "Cache hits", "Retries"][traffic]}</small>
            </div>
            <Tabs
              items={["Requests", "Cached", "Retries"]}
              value={traffic}
              set={setTraffic}
            />
            <div className="plot">
              <div className="axis">
                {[100, 75, 50, 25, 0].map((n) => (
                  <span key={n}>{n}k</span>
                ))}
              </div>
              <svg
                className="curve"
                viewBox="0 0 300 100"
                preserveAspectRatio="none"
                role="img"
                aria-label={line
                  .map((n, i) => days[i] + " " + n + "k")
                  .join(", ")}
              >
                <polyline
                  points={line
                    .map((n, i) => i * 50 + "," + (100 - n))
                    .join(" ")}
                  fill="none"
                  stroke="var(--accent)"
                  strokeWidth="2"
                  vectorEffect="non-scaling-stroke"
                />
              </svg>
              <Week />
            </div>
            <Link className="wide" to="/workspace#logs">
              <Activity /> Explore request logs
            </Link>
          </section>
        </div>
        <div>
          <section>
            <h3>
              API protocols{" "}
              <Link to="/catalog">
                32 <ArrowRight />
              </Link>
            </h3>
            <div className="ring">
              <div>
                32<small>Total APIs</small>
              </div>
            </div>
            {protocols.map((s, i) => (
              <div className="row compact" key={s}>
                <i style={{ background: colors[i] }} />
                <div>{s}</div>
                {counts[i]}
                <small>{((counts[i] * 100) / 32).toFixed(1)}%</small>
              </div>
            ))}
          </section>
          <section>
            <h3>API visibility</h3>
            <div className="stat">
              24 <small>Public APIs</small>
            </div>
            <Meter values={[24, 5, 3]} />
            <div className="legend">
              {["Public", "Private", "Draft"].map((s, i) => (
                <span key={s}>
                  <i style={{ background: colors[i] }} />
                  {[24, 5, 3][i]} {s}
                </span>
              ))}
            </div>
          </section>
          <section>
            <h3>
              API keys{" "}
              <Link to="/workspace#keys">
                Manage <ArrowRight />
              </Link>
            </h3>
            <div className="stat">
              27 <small>Active keys</small>
            </div>
            <div className="ticks" />
            <div className="legend">
              <span>27 active</span>
              <span>9 revoked</span>
            </div>
          </section>
          <section>
            <h3>
              <Radio /> Connect your workspace
            </h3>
            <p>Sign in to see live usage and manage APIs.</p>
            <Link className="wide" to="/workspace">
              Open workspace <ArrowRight />
            </Link>
          </section>
        </div>
      </div>
    </div>
  );
}
