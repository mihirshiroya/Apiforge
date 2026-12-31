import { Console } from "./Console";
import { Billing, Estimate } from "./Billing";
import { useEffect, useState } from "react";
import type { request } from "./Workspace";
type App = { id: string; name: string };
type Sub = App & {
  mine: boolean;
  plan: string;
  status: string;
  used: number;
  quota: number;
};
type Plan = App & {
  spec: string;
  operations: string;
  examples?: string;
  pricing: string;
  plan: string;
  major: number;
  description: string;
  slug: string;
};
type Key = {
  id: string;
  environment: string;
  expires: string;
  last_used: string;
  methods: string;
};
export function Access({
  panel,
  tenant,
  send,
  manager,
}: {
  tenant: string;
  send: typeof request;
  panel: string;
  manager: boolean;
}) {
  const [apps, setApps] = useState<App[]>([]);
  const [subs, setSubs] = useState<Sub[]>([]);
  const [plans, setPlans] = useState<Plan[]>([]);
  const [keys, setKeys] = useState<Key[]>([]);
  const [query, search] = useState("");
  const [secret, reveal] = useState("");
  const [message, show] = useState("");
  const base = "/" + tenant;
  async function update(path?: string, data?: unknown, method = "POST") {
    show("Loading…");
    try {
      if (path) {
        const result = await send(base + path, data, method);
        if (result?.key) reveal(result.key);
      }
      const [a, s, p, k] = await Promise.all(
        ["applications", "subscriptions", "catalog", "keys"].map((p) =>
          send(base + "/" + p),
        ),
      );
      setApps(a);
      setSubs(s);
      setPlans(p);
      setKeys(k);
      show("");
    } catch (e) {
      show(e instanceof Error ? e.message : "Request failed");
    }
  }
  useEffect(() => {
    void update();
  }, [tenant]);
  return (
    <>
      {(!panel || panel === "billing") && (
        <Billing base={base + "/invoices"} send={send} />
      )}

      <p role="status">{message}</p>
      <div hidden={!!panel && panel !== "apps"}>
        <h2 id="apps">Developer apps</h2>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void update(
              "/applications",
              Object.fromEntries(new FormData(e.currentTarget)),
            );
          }}
        >
          <input name="name" placeholder="Application name" required />
          <button>Create app</button>
        </form>
        <h2>Catalog</h2>
        <a href={"/?tenant=" + tenant}>Public catalog link</a>
        <input
          type="search"
          placeholder="Find an API"
          value={query}
          onChange={(e) => search(e.target.value)}
        />
        <button onClick={() => update()}>Refresh</button>
        {!plans.length && <p>No plans available.</p>}
        {plans
          .filter((p) => p.name.toLowerCase().includes(query.toLowerCase()))
          .map((p) => (
            <article key={p.id}>
              <div>
                <strong>
                  {p.name} · {p.plan}
                </strong>
                <p>{p.description}</p>
                <Console tenant={tenant} api={p} />
                <Estimate pricing={p.pricing} />
                <code>
                  {tenant}.localhost/{p.slug}/v{p.major}
                </code>
              </div>
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  void update("/subscriptions", {
                    plan: p.id,
                    application: new FormData(e.currentTarget).get(
                      "application",
                    ),
                  });
                }}
              >
                <select name="application" aria-label="Application">
                  {apps.map((a) => (
                    <option key={a.id} value={a.id}>
                      {a.name}
                    </option>
                  ))}
                </select>
                <button disabled={!apps.length}>Subscribe</button>
              </form>
            </article>
          ))}
      </div>
      <div hidden={!!panel && panel !== "subscriptions"}>
        <h2 id="subscriptions">Subscriptions</h2>
        {!subs.length && <p>No subscriptions.</p>}
        {subs.map((s) => (
          <article key={s.id}>
            <strong>
              {s.name} · {s.plan} · {s.status}
            </strong>
            <label>
              {s.used} of {s.quota} calls this month{" "}
              <progress value={s.used} max={s.quota} />
            </label>
            {manager &&
              s.status !== "CANCELLED" &&
              ["ACTIVE", "SUSPENDED", "CANCELLED"]
                .filter((status) => status !== s.status)
                .map((status) => (
                  <button
                    key={status}
                    onClick={() => {
                      if (
                        confirm(
                          "Set " +
                            status +
                            "? Suspension and cancellation revoke all keys.",
                        )
                      )
                        void update(
                          "/subscriptions/" + s.id,
                          { status },
                          "PUT",
                        );
                    }}
                  >
                    {status}
                  </button>
                ))}
            {s.mine && s.status === "ACTIVE" && (
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  const data = new FormData(e.currentTarget);
                  void update("/subscriptions/" + s.id + "/keys", {
                    ...Object.fromEntries(data),
                    days: Number(data.get("days")),
                  });
                }}
              >
                <select name="environment" aria-label="Environment">
                  <option>test</option>
                  <option>live</option>
                </select>
                <input
                  name="methods"
                  aria-label="Allowed methods"
                  defaultValue="GET"
                  required
                />
                <input
                  type="number"
                  name="days"
                  defaultValue={30}
                  min={1}
                  max={365}
                  aria-label="Days until expiry"
                  required
                />
                <button>Generate key</button>
              </form>
            )}
          </article>
        ))}
      </div>
      {secret && (
        <dialog open>
          <h2>Save your key now</h2>
          <p>This secret cannot be shown again.</p>
          <code>{secret}</code>
          <p>
            <button onClick={() => navigator.clipboard.writeText(secret)}>
              Copy
            </button>{" "}
            <button onClick={() => reveal("")}>Dismiss</button>
          </p>
        </dialog>
      )}
      <div hidden={!!panel && panel !== "keys"}>
        <h2 id="keys">API keys</h2>
        {!keys.length && <p>No keys.</p>}
        {keys.map((k) => (
          <article key={k.id}>
            <div>
              {k.environment} · {k.id} · {k.methods}
              <p>
                Expires {k.expires} · Last used {k.last_used ?? "never"}
              </p>
            </div>
            <button
              onClick={() => {
                if (confirm("Rotate for 30 days with five minutes of overlap?"))
                  void update("/keys/" + k.id + "/rotate");
              }}
            >
              Rotate
            </button>
            <button
              onClick={() => {
                if (confirm("Revoke this key?"))
                  void update("/keys/" + k.id, undefined, "DELETE");
              }}
            >
              Revoke
            </button>
          </article>
        ))}
      </div>
    </>
  );
}
