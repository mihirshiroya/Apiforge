import { useState } from "react";
import type { request } from "./Workspace";

type Change = { field: string; before: unknown; after: unknown };
export function PolicyFile({
  url,
  send,
  refresh,
}: {
  url: string;
  send: typeof request;
  refresh: () => Promise<void>;
}) {
  const [text, edit] = useState("");
  const [changes, review] = useState<Change[]>();
  const [message, show] = useState("");
  const [busy, wait] = useState(false);
  function setText(value: string) {
    edit(value);
    review(undefined);
    show("");
  }
  async function run(action: () => Promise<void>) {
    wait(true);
    show("");
    try {
      await action();
    } catch (e) {
      review(undefined);
      const reason = e instanceof Error ? e.message : "Unable to load policy";
      show(
        reason.includes("(409)")
          ? "Policy changed. Load the current revision and review your edits."
          : reason.includes("(400)")
            ? "Invalid configuration. Check the version, fields and limits."
            : e instanceof SyntaxError
              ? "Enter valid JSON."
              : reason,
      );
    } finally {
      wait(false);
    }
  }
  return (
    <details className="policy-document">
      <summary>Import or export policy</summary>
      <fieldset disabled={busy}>
        <button
          onClick={() =>
            run(async () => setText(JSON.stringify(await send(url), null, 2)))
          }
        >
          Load current policy
        </button>
        <label>
          Import JSON
          <input
            type="file"
            accept=".json"
            onChange={(e) => {
              const file = e.target.files?.[0];
              e.target.value = "";
              if (file)
                void run(async () => {
                  if (file.size > 100000) throw Error("File exceeds 100 KB.");
                  setText(await file.text());
                });
            }}
          />
        </label>
        <label>
          Configuration
          <textarea
            rows={12}
            spellCheck={false}
            value={text}
            onChange={(e) => setText(e.target.value)}
          />
        </label>
        {text && (
          <a
            href={
              "data:application/json;charset=utf-8," + encodeURIComponent(text)
            }
            download="apiforge-policy.json"
          >
            Download JSON
          </a>
        )}
        <button
          disabled={!text}
          onClick={() =>
            run(async () =>
              review(await send(url + "/preview", JSON.parse(text))),
            )
          }
        >
          Preview changes
        </button>
        {changes &&
          (!changes.length ? (
            <p>Already up to date.</p>
          ) : (
            <>
              <ul>
                {changes.map((c) => (
                  <li key={c.field}>
                    <strong>{c.field}</strong> {JSON.stringify(c.before)} →{" "}
                    {JSON.stringify(c.after)}
                  </li>
                ))}
              </ul>
              <button
                onClick={() =>
                  run(async () => {
                    await send(url, JSON.parse(text), "PUT");
                    review(undefined);
                    await refresh();
                  })
                }
              >
                Apply reviewed policy
              </button>
            </>
          ))}
      </fieldset>
      <p role="status">{busy ? "Working…" : message}</p>
    </details>
  );
}
