import { useEffect, useState } from "react";
import type { request } from "./Workspace";
type Invoice = {
  id: string;
  period: string;
  total: number;
  due: number;
  paid: number;
  mine: boolean;
  calls: number;
  input_tokens: number;
  output_tokens: number;
};
export function Billing({
  base,
  send,
}: {
  base: string;
  send: typeof request;
}) {
  const [rows, set] = useState<Invoice[]>([]);
  const [error, show] = useState("");
  async function refresh(id?: string, action?: string) {
    try {
      if (action === "pdf") {
        const link = document.createElement("a");
        link.href = URL.createObjectURL(await send(base + "/" + id + "/pdf"));
        link.download = id + ".pdf";
        link.click();
        setTimeout(() => URL.revokeObjectURL(link.href), 2000);
      } else if (id) await send(base + "/" + id + "/test-payment", {});
      set(await send(base));
      show("");
    } catch {
      show("Billing request failed.");
    }
  }
  useEffect(() => {
    void refresh();
  }, [base]);
  return (
    <details id="billing">
      <summary>Invoices and revenue</summary>
      <p>
        {error ||
          "Payments received · $" +
            rows.reduce((s, i) => s + Number(i.paid), 0).toFixed(2)}
      </p>
      <button onClick={() => refresh()}>Refresh invoices</button>
      {!rows.length && <p>No invoices issued.</p>}
      {rows.map((i) => (
        <article key={i.id}>
          {i.period} · {i.calls} calls · {i.input_tokens} input tokens ·{" "}
          {i.output_tokens} output tokens · USD {i.total} · Due {i.due}
          <button onClick={() => refresh(i.id, "pdf")}>PDF</button>
          {i.mine && i.due > 0 && (
            <button
              onClick={() => {
                if (confirm("Simulate payment?")) void refresh(i.id);
              }}
            >
              Pay in test mode
            </button>
          )}
        </article>
      ))}
    </details>
  );
}
export function Estimate({ pricing }: { pricing: string }) {
  const [n, set] = useState(1000);
  const [output, setOutput] = useState(500);
  const {
    model,
    monthly = 0,
    unit = 0,
    threshold = 0,
    additional = 0,
  } = JSON.parse(pricing);
  const amount: Record<string, number> = {
    FREE: 0,
    TOKENS: (n * unit + output * additional) / 1000,
    FLAT: monthly,
    PER_REQUEST: n * unit,
    TIERED:
      Math.min(n, threshold) * unit + Math.max(0, n - threshold) * additional,
    INCLUDED: monthly + Math.max(0, n - threshold) * additional,
  };
  return (
    <details>
      <summary>{model} · Estimate cost</summary>
      <input
        type="number"
        min={0}
        value={n}
        onChange={(e) => set(+e.target.value)}
      />{" "}
      {model === "TOKENS" ? (
        <>
          input tokens{" "}
          <input
            aria-label="Output tokens"
            type="number"
            min={0}
            value={output}
            onChange={(e) => setOutput(+e.target.value)}
          />{" "}
          output tokens
        </>
      ) : (
        "calls per month"
      )}{" "}
      · USD {(amount[model] ?? 0).toFixed(2)}
    </details>
  );
}
