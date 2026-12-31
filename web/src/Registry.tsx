import { PolicyFile } from "./PolicyFile";
import { useEffect, useState } from "react";
import type { request } from "./Workspace";
type Api = { name: string; id: string };
type Version = {
  revision: number;
  configurable: boolean;
  ai_enabled: boolean;
  streams_enabled: boolean;
  grpc_enabled: boolean;
  plugin_ids: string;
  policy?: string;
  id: string;
  state: string;
  upstream: string;
  major: number;
  operations: string;
};
const transitions: Record<string, string> = {
  DRAFT: "PUBLISHED",
  PUBLISHED: "DEPRECATED",
  DEPRECATED: "RETIRED",
};
export function Registry({
  tenant,
  send,
}: {
  tenant: string;
  send: typeof request;
}) {
  const [apis, setApis] = useState<Api[]>([]);
  const [api, select] = useState("");
  const [versions, setVersions] = useState<Version[]>([]);
  const [message, show] = useState("");
  const base = "/" + tenant;
  const list = base + "/apis";
  const path = list + "/" + api + "/versions";
  async function run(action: () => Promise<void>) {
    show("Working…");
    try {
      await action();
      show("");
    } catch (e) {
      show(e instanceof Error ? e.message : "Request failed");
    }
  }
  useEffect(() => {
    void run(async () => {
      const result = await send(list);
      setApis(result);
      select(result[0]?.id ?? "");
    });
  }, [list, send]);
  useEffect(() => {
    let active = true;
    setVersions([]);
    if (api)
      void run(async () => {
        const result = await send(path);
        if (active) setVersions(result);
      });
    return () => {
      active = false;
    };
  }, [api, path, send]);
  return (
    <>
      <h2 id="registry">API registry</h2>
      <p role="status">{message}</p>
      <details open={!apis.length}>
        <summary>Register an API</summary>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            const data = Object.fromEntries(new FormData(e.currentTarget));
            void run(async () => {
              const created = await send(list, data);
              setApis(await send(list));
              select(created);
            });
          }}
        >
          <input name="name" placeholder="API name" required />
          <input
            name="slug"
            placeholder="URL slug"
            pattern="[a-z][a-z0-9\-]{0,62}"
            required
          />
          <input name="description" placeholder="Description" />
          <select name="visibility">
            <option>PRIVATE</option>
            <option>PUBLIC</option>
            <option>INVITE</option>
          </select>
          <button>Register</button>
        </form>
      </details>
      {api && (
        <>
          <select
            aria-label="Manage API"
            value={api}
            onChange={(e) => select(e.target.value)}
          >
            {apis.map((a) => (
              <option key={a.id} value={a.id}>
                {a.name}
              </option>
            ))}
          </select>
          <form
            key={api}
            onSubmit={(e) => {
              e.preventDefault();
              const data = new FormData(e.currentTarget);
              void run(async () => {
                const file = data.get("file") as File;
                if (file.size > 1000000)
                  throw Error("Maximum file size is 1 MB");
                await send(path, {
                  major: Number(data.get("major")),
                  upstream: data.get("upstream"),
                  specification: await file.text(),
                });
                setVersions(await send(path));
              });
            }}
          >
            <input
              type="number"
              aria-label="Major version"
              min={1}
              defaultValue={1}
              name="major"
              required
            />
            <input
              type="url"
              name="upstream"
              placeholder="Upstream URL"
              required
            />
            <input type="file" name="file" accept=".json,.yaml,.yml" required />
            <button>Import OpenAPI 3</button>
          </form>
          {!versions.length && <p>No versions yet.</p>}
          {versions.map((v) => (
            <article key={v.id}>
              <div>
                <strong>
                  /v{v.major} · {v.state}
                </strong>
                <p>{v.upstream}</p>
                <p>
                  Removed since previous version:{" "}
                  {(
                    (versions.find((old) => old.major === v.major - 1)
                      ? JSON.parse(
                          versions.find((old) => old.major === v.major - 1)!
                            .operations,
                        )
                      : []) as string[]
                  )
                    .filter((x) => !JSON.parse(v.operations).includes(x))
                    .join(", ") || "None"}
                </p>
                {v.state !== "RETIRED" && (
                  <PolicyEditor
                    key={v.revision}
                    version={v}
                    save={(data) =>
                      run(async () => {
                        await send(
                          base + "/versions/" + v.id + "/policy",
                          data,
                          "PUT",
                        );
                        setVersions(await send(path));
                      })
                    }
                  />
                )}
                {v.configurable && v.state !== "RETIRED" && (
                  <PolicyFile
                    key={"config-" + v.revision}
                    url={base + "/versions/" + v.id + "/configuration"}
                    send={send}
                    refresh={async () => setVersions(await send(path))}
                  />
                )}
                {v.state === "PUBLISHED" && (
                  <form
                    onSubmit={(e) => {
                      e.preventDefault();
                      const data = new FormData(e.currentTarget);
                      void run(async () => {
                        await send(base + "/plans", {
                          version: v.id,
                          name: data.get("name"),
                          approval: data.has("approval"),
                          pricing: Object.fromEntries(
                            [
                              "model",
                              "monthly",
                              "unit",
                              "threshold",
                              "additional",
                            ].map((k) => [k, data.get(k)]),
                          ),
                          rate: Number(data.get("rate")),
                          burst: Number(data.get("burst")),
                          quota: Number(data.get("quota")),
                          soft: data.has("soft"),
                        });
                        alert("Plan created. Refresh the catalog.");
                      });
                    }}
                  >
                    <input name="name" defaultValue="Free" required />
                    {v.ai_enabled && JSON.parse(v.policy ?? "{}").ai && (
                      <p>
                        TOKENS uses unit for 1,000 input tokens and additional
                        for 1,000 output tokens in USD.
                      </p>
                    )}
                    <select name="model">
                      {[
                        "FREE",
                        "FLAT",
                        "PER_REQUEST",
                        "TIERED",
                        "INCLUDED",
                        ...(v.ai_enabled && JSON.parse(v.policy ?? "{}").ai
                          ? ["TOKENS"]
                          : []),
                      ].map((x) => (
                        <option key={x}>{x}</option>
                      ))}
                    </select>
                    {["monthly", "unit", "threshold", "additional"].map((x) => (
                      <label key={x}>
                        {x}{" "}
                        <input
                          name={x}
                          type="number"
                          defaultValue={0}
                          min={0}
                          step={x === "threshold" ? 1 : "any"}
                          required
                        />
                      </label>
                    ))}
                    <label>
                      Requests per second{" "}
                      <input
                        type="number"
                        min="1"
                        max="100000"
                        name="rate"
                        defaultValue={10}
                        required
                      />
                    </label>
                    <label>
                      Burst{" "}
                      <input
                        type="number"
                        min="1"
                        max="100000"
                        name="burst"
                        defaultValue={20}
                        required
                      />
                    </label>
                    <label>
                      Monthly quota{" "}
                      <input
                        type="number"
                        min="1"
                        max="1000000000000"
                        name="quota"
                        defaultValue={10000}
                        required
                      />
                    </label>
                    <label>
                      <input type="checkbox" name="soft" /> Allow overage
                    </label>
                    <label>
                      <input type="checkbox" name="approval" /> Require approval
                    </label>
                    <button>Add plan</button>
                  </form>
                )}
                {v.state === "PUBLISHED" && (
                  <button
                    onClick={() =>
                      void send(base + "/versions/" + v.id + "/deployment")
                        .then((rows) =>
                          show(
                            rows.length
                              ? "Gateway ID : revision : circuit " +
                                  rows.join(", ")
                              : "Waiting for gateway",
                          ),
                        )
                        .catch(() => show("Status unavailable"))
                    }
                  >
                    Check deployment
                  </button>
                )}
                {JSON.parse(v.operations).map((op: string) => (
                  <div key={op}>{op}</div>
                ))}
              </div>
              {transitions[v.state] && (
                <button
                  onClick={() => {
                    const state = transitions[v.state];
                    if (
                      confirm("Move version " + v.major + " to " + state + "?")
                    )
                      void run(async () => {
                        await send(
                          base + "/versions/" + v.id + "/state",
                          state,
                        );
                        setVersions(await send(path));
                      });
                  }}
                >
                  {
                    (
                      {
                        DRAFT: "Publish",
                        PUBLISHED: "Deprecate",
                        DEPRECATED: "Retire",
                      } as Record<string, string>
                    )[v.state]
                  }
                </button>
              )}
            </article>
          ))}
        </>
      )}
    </>
  );
}
function PolicyEditor({
  version,
  save,
}: {
  version: Version;
  save: (value: unknown) => void;
}) {
  const policy = version.policy
    ? JSON.parse(version.policy)
    : {
        maxBytes: 1048576,
        timeoutMs: 5000,
        concurrency: 32,
        allow: [],
        deny: [],
        origin: "",
      };
  const available = (version.plugin_ids ?? "").split(",").filter(Boolean);
  const [plugins, selectPlugins] = useState<string[]>(policy.plugins ?? []);
  return (
    <details>
      <summary>Gateway policy</summary>
      <form
        onSubmit={(e) => {
          e.preventDefault();
          const data = new FormData(e.currentTarget);
          function ips(name: string) {
            return String(data.get(name))
              .split(",")
              .map((s) => s.trim())
              .filter(Boolean);
          }
          save({
            origin: data.get("origin"),
            canary: data.get("canary"),
            weight: Number(data.get("weight")),
            ai: version.ai_enabled ? data.has("ai") : Boolean(policy.ai),
            plugins,
            grpc: version.grpc_enabled
              ? data.has("grpc")
              : Boolean(policy.grpc),
            streamSeconds: Number(
              data.get("streamSeconds") ?? policy.streamSeconds ?? 0,
            ),
            cacheSeconds: Number(data.get("cacheSeconds")),
            allow: ips("allow"),
            deny: ips("deny"),
            timeoutMs: Number(data.get("timeoutMs")),
            concurrency: Number(data.get("concurrency")),
            maxBytes: Number(data.get("maxBytes")),
          });
        }}
      >
        <label>
          Timeout (ms)
          <input
            type="number"
            required
            min={100}
            max={30000}
            name="timeoutMs"
            defaultValue={policy.timeoutMs}
          />
        </label>
        <label>
          Max bytes
          <input
            type="number"
            required
            min={1}
            max={8388608}
            name="maxBytes"
            defaultValue={policy.maxBytes}
          />
        </label>
        <label>
          Concurrent requests
          <input
            type="number"
            required
            min={1}
            max={256}
            name="concurrency"
            defaultValue={policy.concurrency}
          />
        </label>
        <label>
          Canary HTTPS origin (requires gateway flag)
          <input
            name="canary"
            type="url"
            placeholder="https://next.example.org"
            defaultValue={policy.canary ?? ""}
          />
        </label>
        <label>
          Traffic to canary (%)
          <input
            name="weight"
            type="number"
            min="0"
            max="100"
            required
            defaultValue={policy.weight ?? 0}
          />
        </label>
        {version.grpc_enabled && (
          <label>
            <input name="grpc" type="checkbox" defaultChecked={policy.grpc} />{" "}
            Native gRPC over HTTP/2
            <small>
              Publish POST /package.Service/Method. Clients send x-forge-api
              with the API slug and version, such as orders/v1. Timeout and body
              limits apply to the entire call.
            </small>
          </label>
        )}
        {version.streams_enabled && (
          <label>
            WebSocket and SSE lifetime (seconds)
            <input
              name="streamSeconds"
              type="number"
              min="0"
              max="86400"
              defaultValue={policy.streamSeconds ?? 0}
            />
            <small>
              Zero disables streams. Use a GET operation with a WebSocket
              upgrade or Accept: text/event-stream. Send credentials in headers.
              One request per connection.
            </small>
          </label>
        )}
        <label>
          {version.ai_enabled && (
            <>
              <input name="ai" type="checkbox" defaultChecked={policy.ai} />{" "}
              Meter AI response tokens
            </>
          )}
        </label>
        <label>
          Cache public JSON GETs (seconds, 0 disables)
          <input
            name="cacheSeconds"
            type="number"
            min="0"
            max="300"
            required
            defaultValue={policy.cacheSeconds ?? 0}
          />
        </label>
        <label>
          Allowed browser origin
          <input name="origin" type="url" defaultValue={policy.origin} />
        </label>
        <label>
          Allowed IPs
          <input name="allow" defaultValue={policy.allow.join(",")} />
        </label>
        <label>
          Blocked IPs
          <input name="deny" defaultValue={policy.deny.join(",")} />
        </label>
        {(available.length > 0 || plugins.length > 0) && (
          <fieldset>
            <legend>Gateway filters</legend>
            <p>
              Filters run from top to bottom after authentication and before
              quota checks. The first rejection stops the request.
            </p>
            <ol>
              {plugins.map((id, i) => (
                <li key={id}>
                  <code>{id}</code>{" "}
                  {!available.includes(id) &&
                    "Unavailable. Remove to restore traffic."}
                  <button
                    type="button"
                    aria-label={"Move " + id + " up"}
                    disabled={i === 0}
                    onClick={() => {
                      const next = [...plugins];
                      [next[i - 1], next[i]] = [id, next[i - 1]];
                      selectPlugins(next);
                    }}
                  >
                    Move up
                  </button>
                  <button
                    type="button"
                    aria-label={"Remove " + id}
                    onClick={() =>
                      selectPlugins(plugins.filter((v) => v !== id))
                    }
                  >
                    Remove
                  </button>
                </li>
              ))}
            </ol>
            <label>
              Add filter
              <select
                value=""
                disabled={plugins.length >= 8}
                onChange={(e) => {
                  if (e.target.value)
                    selectPlugins([...plugins, e.target.value]);
                }}
              >
                <option value="">Choose an approved filter</option>
                {available
                  .filter((id) => !plugins.includes(id))
                  .map((id) => (
                    <option key={id}>{id}</option>
                  ))}
              </select>
            </label>
            {plugins.includes("maintenance") && (
              <p role="alert">
                Maintenance blocks all authenticated requests with status 503.
              </p>
            )}
            {plugins.includes("require-idempotency") && (
              <p>
                POST, PUT and PATCH must include an Idempotency-Key header. The
                provider handles deduplication.
              </p>
            )}
            {plugins.includes("trace-tag") && (
              <p>
                Adds X-Forge-Plugin-Trace to requests and responses. Unique
                trace IDs prevent cache hits.
              </p>
            )}
          </fieldset>
        )}
        <button>Save policy</button>
      </form>
    </details>
  );
}
