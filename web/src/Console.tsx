import { useState } from "react";
type Docs = {
  slug: string;
  major: number;
  operations: string;
  examples?: string;
  spec: string;
};
export function Console({ tenant, api }: { tenant: string; api: Docs }) {
  const ops: string[] = JSON.parse(api.operations);
  const [op, choose] = useState(ops[0]);
  const [method, path] = op.split(" ");
  const examples = Object.keys(
    JSON.parse(api.examples ?? "{}")[op] ?? {},
  ).sort();
  const [result, show] = useState("");
  const prefix = "/" + api.slug + "/v" + api.major;
  const url =
    (import.meta.env.DEV
      ? "http://" + tenant + ".localhost:8081"
      : location.origin + "/try/" + tenant) +
    prefix +
    path;
  const download = () => {
    const link = document.createElement("a");
    link.href = URL.createObjectURL(
      new Blob([api.spec], { type: "text/plain" }),
    );
    link.download = api.slug + ".yaml";
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 5000);
  };
  return (
    <details>
      <summary>Documentation and console</summary>
      <button onClick={download}>Download OpenAPI</button>
      <pre>{api.spec}</pre>
      <select
        aria-label="Operation"
        value={op}
        onChange={(e) => choose(e.target.value)}
      >
        {ops.map((x) => (
          <option key={x}>{x}</option>
        ))}
      </select>
      <pre>
        {"curl -X " +
          method +
          ' -H "X-API-Key: $API_KEY" ' +
          JSON.stringify(url) +
          "\nfetch(" +
          JSON.stringify(url) +
          ', {method: "' +
          method +
          '", headers: {"X-API-Key": key}})\nHttpRequest.newBuilder(URI.create(' +
          JSON.stringify(url) +
          ')).header("X-API-Key", key).method("' +
          method +
          '", HttpRequest.BodyPublishers.noBody()).build()\nrequests.request("' +
          method +
          '", ' +
          JSON.stringify(url) +
          ', headers={"X-API-Key": key})'}
      </pre>
      <form
        key={op}
        onSubmit={async (e) => {
          e.preventDefault();
          const data = new FormData(e.currentTarget);
          const concrete = path.replace(/\{([^}]+)\}/g, (_, key) =>
            encodeURIComponent(String(data.get("arg-" + key))),
          );
          if (concrete.split("/").some((v) => v === "." || v === "..")) return;
          if (method !== "GET" && !confirm("Send this " + method + " request?"))
            return;
          e.currentTarget.reset();
          try {
            const response = await fetch("/try/" + tenant + prefix + concrete, {
              method,
              headers: {
                ...(data.get("example")
                  ? { "X-Forge-Example": String(data.get("example")) }
                  : {}),
                ...(data.get("scheme") === "jwt"
                  ? { Authorization: "Bearer " + data.get("key") }
                  : { "X-API-Key": String(data.get("key")) }),
                "Content-Type": "application/json",
              },
              credentials: "omit",
              redirect: "error",
              body: ["GET", "HEAD"].includes(method)
                ? undefined
                : String(data.get("body") ?? ""),
            });
            show(
              response.status +
                " " +
                (response.headers.get("X-Request-ID") ?? "") +
                (response.headers.get("X-Forge-Cache")
                  ? " · Cache " + response.headers.get("X-Forge-Cache")
                  : "") +
                " " +
                (await response.text()).slice(0, 20000),
            );
          } catch {
            show("Request failed");
          }
        }}
      >
        {examples.length > 0 && (
          <label>
            Sandbox response
            <select name="example">
              <option value="">Automatic</option>
              {examples.map((k) => (
                <option key={k}>{k}</option>
              ))}
            </select>
          </label>
        )}
        {Array.from(path.matchAll(/\{([^}]+)\}/g), (m) => (
          <input key={m[1]} name={"arg-" + m[1]} placeholder={m[1]} required />
        ))}
        <label>
          Authentication
          <select name="scheme">
            <option value="key">API key</option>
            <option value="jwt">JWT (requires gateway flag)</option>
          </select>
        </label>
        <input
          type="password"
          name="key"
          placeholder="API key or token"
          aria-label="API key or token"
          autoComplete="off"
          required
        />
        {!["GET", "HEAD"].includes(method) && (
          <textarea name="body" placeholder="JSON body" />
        )}
        <button>Send request</button>
      </form>
      <pre>{result}</pre>
    </details>
  );
}
