import { useLocation, Link } from "react-router-dom";
import { Spikes } from "./Spikes";
import { seed, Checklist } from "./Demo";
import { Admin } from "./Admin";
import { lazy, Suspense } from "react";
const Analytics = lazy(() => import("./Analytics"));
import { Logs } from "./Logs";
import { Access } from "./Access";
import { Registry } from "./Registry";
import { useState, useEffect } from "react";
import Keycloak from "keycloak-js";

const roles = ["DEVELOPER", "PUBLISHER", "ANALYST", "OWNER"];
type Team = {
  anomalies_enabled: boolean;
  sso_provider: string;
  tenant_id: string;
  name: string;
  role: string;
};
type Member = { email: string; subject: string; role: string };
const auth = new Keycloak({
  url: import.meta.env.DEV
    ? import.meta.env.VITE_BROKER_DEMO === "1"
      ? "http://127.0.0.1:8280"
      : "http://127.0.0.1:8180"
    : location.origin + "/auth",
  realm: "forge",
  clientId: "portal",
});
let initialized: Promise<boolean> | undefined;
export async function request(
  path: string,
  body?: unknown,
  method = body === undefined ? "GET" : "POST",
) {
  await auth.updateToken(30);
  const response = await fetch("/api/v1/tenants" + path, {
    method,
    headers: {
      Authorization: "Bearer " + auth.token,
      "Content-Type": "application/json",
    },
    body: JSON.stringify(body),
  });
  if (!response.ok)
    throw Error(
      response.status === 403
        ? "Permission denied"
        : response.status === 404
          ? "Resource missing or invitation expired"
          : "Request failed (" + response.status + ")",
    );
  if (response.headers.get("content-type")?.includes("application/pdf"))
    return response.blob();
  const text = await response.text();
  if (response.headers.get("content-type")?.includes("text/csv")) return text;
  return text ? JSON.parse(text) : undefined;
}
export function Workspace() {
  const [signed, setSigned] = useState<boolean>();
  const [teams, setTeams] = useState<Team[]>([]);
  const [id, select] = useState("");
  const [members, setMembers] = useState<Member[]>([]);
  const hash = useLocation().hash.slice(1);
  const panel = [
    "apps",
    "subscriptions",
    "keys",
    "billing",
    "registry",
    "logs",
    "analytics",
    "members",
  ].includes(hash)
    ? hash
    : "";
  const [message, show] = useState("");
  const [invitation] = useState(() =>
    typeof window !== "undefined"
      ? location.hash.match(/^#invite=([a-f0-9-]{36})\/([a-f0-9-]{36})$/)
      : null,
  );
  const [history, setHistory] = useState("");
  const team = teams.find((t) => t.tenant_id === id);
  const [providers, setProviders] = useState<string[]>([]);
  const provider = String(auth.tokenParsed?.forge_idp ?? "");
  const locked = Boolean(team?.sso_provider && team.sso_provider !== provider);
  const owner = !locked && team?.role === "OWNER";
  useEffect(() => {
    void fetch("/api/sso/providers")
      .then((r) => r.json())
      .then(setProviders)
      .catch(() => setProviders([]));
  }, []);

  async function run(action: () => Promise<void>) {
    show("Working…");
    try {
      await action();
      show("");
    } catch (e) {
      show(e instanceof Error ? e.message : "Sign in again");
    }
  }
  async function refresh(preferred?: string) {
    const list: Team[] = await request("");
    setTeams(list);
    select(preferred ?? list[0]?.tenant_id ?? "");
  }
  useEffect(() => {
    void run(async () => {
      initialized ??= auth.init({
        pkceMethod: "S256",
        checkLoginIframe: false,
        responseMode: "query",
      });
      const ok = await initialized;
      setSigned(ok);
      if (ok) await refresh();
    });
  }, []);
  useEffect(() => {
    let current = true;
    setMembers([]);
    setHistory("");
    if (owner)
      request("/" + id + "/members")
        .then((m) => {
          if (current) setMembers(m);
        })
        .catch(() => show("Cannot load members"));
    return () => {
      current = false;
    };
  }, [id, owner]);
  return (
    <>
      <div className="workspace-title">
        <div>
          <h1>
            {panel
              ? (
                  {
                    registry: "API management",
                    apps: "Developer portal",
                    keys: "Key management",
                    analytics: "Traffic overview",
                    subscriptions: "Plan management",
                    logs: "Traffic investigation",
                    members: "Team & access",
                    billing: "Billing",
                  } as Record<string, string>
                )[panel]
              : "Workspace"}
          </h1>
          {panel && signed && id && (
            <Link to="/workspace">← All workspace tools</Link>
          )}
        </div>
        {signed && (
          <div className="actions">
            {" "}
            {teams.length ? (
              <select
                aria-label="Current workspace"
                value={id}
                onChange={(e) => select(e.target.value)}
              >
                {teams.map((t) => (
                  <option key={t.tenant_id} value={t.tenant_id}>
                    {t.name} · {t.role}
                  </option>
                ))}
              </select>
            ) : (
              <p>No workspaces yet.</p>
            )}
            <button
              onClick={() => auth.logout({ redirectUri: location.origin })}
            >
              Sign out
            </button>
          </div>
        )}
      </div>
      {signed &&
        auth.tokenParsed?.scope?.split(" ").includes("platform-admin") && (
          <Admin
            send={async (id, n) => {
              await auth.updateToken(30);
              const path = "/api/v1/admin/tenants";
              const headers = {
                Authorization: "Bearer " + auth.token,
                "Content-Type": "application/json",
              };
              if (
                id &&
                !(
                  await fetch(path + "/" + id, {
                    method: "PUT",
                    headers,
                    body: JSON.stringify(n),
                  })
                ).ok
              )
                throw Error();
              const response = await fetch(path, { headers });
              if (!response.ok) throw Error();
              return response.json();
            }}
          />
        )}
      <p role="status">{message}</p>
      {signed === false && (
        <>
          <section className="signin">
            <h2>Access your workspace</h2>
            <p>Sign in or register with a verified email.</p>
            {providers.map((alias) => (
              <button
                key={alias}
                onClick={() =>
                  auth.login({ idpHint: alias, redirectUri: location.href })
                }
              >
                Sign in with {alias}
              </button>
            ))}
            <button onClick={() => auth.login({ redirectUri: location.href })}>
              Sign in
            </button>
          </section>
        </>
      )}
      {signed && (
        <>
          <div hidden={Boolean(panel && id)}>
            <Checklist />
            {import.meta.env.DEV && (
              <button
                disabled={message === "Working…"}
                onClick={() =>
                  void run(async () => refresh(await seed(request)))
                }
              >
                Create demo workspace
              </button>
            )}
            {invitation && (
              <button
                onClick={() =>
                  run(async () => {
                    await request(
                      "/" + invitation[1] + "/accept",
                      invitation[2],
                    );
                    location.replace("/workspace");
                  })
                }
              >
                Accept invitation
              </button>
            )}
            <form
              onSubmit={(e) => {
                e.preventDefault();
                const name = new FormData(e.currentTarget).get("name");
                void run(async () => refresh(await request("", { name })));
              }}
            >
              <input
                name="name"
                placeholder="Workspace name"
                required
                maxLength={100}
              />
              <button>Create workspace</button>
            </form>
          </div>
          {locked ? (
            <p role="alert">
              This workspace requires {team?.sso_provider}. Sign out and sign in
              with this provider.
            </p>
          ) : (
            <>
              {!panel &&
                owner &&
                (providers.length > 0 || team?.sso_provider) && (
                  <details>
                    <summary>Workspace single sign-on</summary>
                    <p>Required provider · {team?.sso_provider || "None"}</p>
                    <p>
                      Members must use this provider for workspace access.
                      Existing gateway keys remain active.
                    </p>
                    {team?.sso_provider || providers.includes(provider) ? (
                      <button
                        onClick={() => {
                          const value = team?.sso_provider ? "" : provider;
                          if (
                            confirm(
                              value
                                ? "Require " + value + " for all members?"
                                : "Allow all sign-in methods again?",
                            )
                          )
                            void run(async () => {
                              await request(
                                "/" + id + "/sso",
                                { provider: value },
                                "PUT",
                              );
                              await refresh(id);
                            });
                        }}
                      >
                        {team?.sso_provider
                          ? "Remove SSO requirement"
                          : "Require " + provider}
                      </button>
                    ) : (
                      <p>
                        Sign in through an approved provider before enabling
                        enforcement.
                      </p>
                    )}
                  </details>
                )}
              {(!panel || panel === "registry") &&
                (owner ||
                  teams.find((t) => t.tenant_id === id)?.role ===
                    "PUBLISHER") && (
                  <Registry tenant={id} key={"registry-" + id} send={request} />
                )}
              {id && (
                <Access
                  panel={panel}
                  tenant={id}
                  key={"access-" + id}
                  send={request}
                  manager={
                    owner ||
                    teams.find((t) => t.tenant_id === id)?.role === "PUBLISHER"
                  }
                />
              )}
              {(!panel || panel === "logs") &&
                id &&
                teams.find((t) => t.tenant_id === id)?.role !== "DEVELOPER" && (
                  <>
                    {team?.anomalies_enabled && (
                      <Spikes tenant={id} send={request} key={"spikes-" + id} />
                    )}
                    <Logs tenant={id} key={"logs-" + id} send={request} />
                  </>
                )}
              {(!panel || panel === "analytics") && id && (
                <Suspense fallback={<p>Loading charts…</p>}>
                  <Analytics key={id} tenant={id} send={request} />
                </Suspense>
              )}
              {panel &&
                id &&
                ((panel === "members" && !owner) ||
                  (panel === "registry" &&
                    !owner &&
                    team?.role !== "PUBLISHER") ||
                  (panel === "logs" && team?.role === "DEVELOPER")) && (
                  <p role="alert">
                    Your current role does not include this view.
                  </p>
                )}
              {(!panel || panel === "members") && owner && (
                <>
                  <h2 id="members">Members</h2>
                  <button
                    onClick={() =>
                      run(async () =>
                        setHistory(
                          JSON.stringify(
                            await request("/" + id + "/deliveries"),
                            null,
                            2,
                          ),
                        ),
                      )
                    }
                  >
                    Notification history
                  </button>
                  <pre>{history}</pre>
                  <form
                    onSubmit={(e) => {
                      e.preventDefault();
                      const data = Object.fromEntries(
                        new FormData(e.currentTarget),
                      );
                      void run(async () => {
                        await request("/" + id + "/invitations", data);
                        alert("Invitation sent");
                      });
                    }}
                  >
                    <input
                      type="email"
                      required
                      name="email"
                      placeholder="Member email"
                    />
                    <select name="role">
                      {roles.map((r) => (
                        <option key={r}>{r}</option>
                      ))}
                    </select>
                    <button>Invite</button>
                  </form>
                  {members.map((m) => (
                    <article key={m.subject}>
                      {m.email}
                      <select
                        aria-label={"Role for " + m.email}
                        disabled={auth.subject === m.subject}
                        value={m.role}
                        onChange={(e) => {
                          const role = e.target.value;
                          if (confirm("Change role to " + role + "?"))
                            void run(async () => {
                              await request(
                                "/" + id + "/members/" + m.subject,
                                { role },
                                "PUT",
                              );
                              setMembers(await request("/" + id + "/members"));
                            });
                        }}
                      >
                        {roles.map((r) => (
                          <option key={r}>{r}</option>
                        ))}
                      </select>
                    </article>
                  ))}
                </>
              )}
            </>
          )}
        </>
      )}
    </>
  );
}
