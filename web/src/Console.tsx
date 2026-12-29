import { collection, queryString } from "./Requests";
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
  const scenarios = JSON.parse(api.examples ?? "{}");
  const examples = Object.keys(scenarios[op] ?? {}).sort();
  const [rows, setRows] = useState<number[]>([]);
  const [next, setNext] = useState(1);
  const [result, show] = useState("");
  const prefix = "/" + api.slug + "/v" + api.major;
  const baseUrl =
    (import.meta.env.DEV
      ? "http://" + tenant + ".localhost:8081"
      : location.origin + "/try/" + tenant) + prefix;
  const url = baseUrl + path;
  const postman = () => {
    const doc = collection(
      api.slug + " v" + api.major,
      baseUrl,
      ops,
      scenarios,
    );
    if (!doc.item.length) {
      show("No supported paths to export");
      return;
    }
    download(
      JSON.stringify(doc, null, 2),
      ".postman_collection.json",
      "application/json",
    );
  };
  const download = (data: string, suffix: string, type: string) => {
    const link = document.createElement("a");
    link.href = URL.createObjectURL(new Blob([data], { type }));
    link.download = api.slug + suffix;
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 5000);
  };
  return (
    <details>
      <summary>Documentation and console</summary>
      <button onClick={() => download(api.spec, ".yaml", "text/plain")}>
        Download OpenAPI
      </button>
      <button onClick={postman}>Export Postman collection</button>
      <p>
        Set apiKey and path variables locally in Postman. Export includes
        supported routes and sandbox scenarios. Your inputs stay out of the
        file.
      </p>
      <pre>{api.spec}</pre>
      <select
        aria-label="Operation"
        value={op}
        onChange={(e) => {
          choose(e.target.value);
          setRows([]);
          show("");
        }}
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
          setRows([]);
          try {
            const response = await fetch(
              "/try/" + tenant + prefix + concrete + queryString(data),
              {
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
              },
            );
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
        <fieldset className="query">
          <legend>Query parameters</legend>
          {rows.map((id, i) => (
            <div key={id}>
              <input
                name="queryName"
                aria-label={"Parameter name " + (i + 1)}
                placeholder="Name"
                required
                maxLength={128}
              />
              <input
                name="queryValue"
                aria-label={"Parameter value " + (i + 1)}
                placeholder="Value"
                maxLength={1024}
              />
              <button
                type="button"
                aria-label={"Remove parameter " + (i + 1)}
                onClick={() => setRows(rows.filter((k) => k !== id))}
              >
                Remove
              </button>
            </div>
          ))}
          <button
            type="button"
            disabled={rows.length >= 20}
            onClick={() => {
              setRows([...rows, next]);
              setNext(next + 1);
            }}
          >
            Add parameter
          </button>
        </fieldset>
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
