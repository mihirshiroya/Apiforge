import { useState } from "react";
export function Admin({
  send,
}: {
  send: (id?: string, value?: number) => Promise<Record<string, string>>;
}) {
  const [tenants, set] = useState<Record<string, string>>({});
  const [error, show] = useState("");
  async function load(id?: string, n?: number) {
    try {
      set(await send(id, n));
      show("");
    } catch {
      show("Administration unavailable");
    }
  }
  return (
    <details>
      <summary>Platform administration</summary>
      <button onClick={() => load()}>List tenant ceilings</button>
      <p>{error}</p>
      {Object.entries(tenants).map(([id, value]) => (
        <form
          key={id}
          onSubmit={(e) => {
            e.preventDefault();
            const limit = Number(new FormData(e.currentTarget).get("limit"));
            if (
              confirm(
                limit === 0 ? "Suspend gateway traffic?" : "Update ceiling?",
              )
            )
              void load(id, limit);
          }}
        >
          <label>
            {id} requests per second{" "}
            <input
              name="limit"
              type="number"
              min={0}
              max={50000}
              required
              defaultValue={value}
            />
          </label>
          <button>Apply</button>
        </form>
      ))}
    </details>
  );
}
