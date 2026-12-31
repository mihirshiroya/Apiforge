import { BookOpen } from "lucide-react";
import { Console } from "./Console";
import { useState, useEffect } from "react";
import { Link, useSearchParams } from "react-router-dom";
type Entry = {
  operations: string;
  spec: string;
  slug: string;
  name: string;
  major: number;
  description: string;
  plan: string;
};
export function Catalog() {
  const [params] = useSearchParams();
  const tenant = params.get("tenant");
  const [list, set] = useState<Entry[]>([]);
  const [query, search] = useState("");
  const [status, show] = useState("");
  useEffect(() => {
    if (!tenant) return;
    const controller = new AbortController();
    show("Loading…");
    fetch("/api/catalog/" + encodeURIComponent(tenant), {
      signal: controller.signal,
    })
      .then((r) => {
        if (!r.ok) throw Error();
        return r.json();
      })
      .then((data) => {
        set(data);
        show("");
      })
      .catch(() => {
        if (!controller.signal.aborted) show("Could not open catalog.");
      });
    return () => controller.abort();
  }, [tenant]);
  if (!tenant)
    return (
      <div className="catalog-start">
        <h1>API catalog</h1>
        <section className="signin">
          <BookOpen />
          <h2>Choose a workspace</h2>
          <p>
            Enter a workspace ID to browse published APIs, compare plans and try
            requests.
          </p>
          <form>
            <input
              aria-label="Workspace ID"
              required
              name="tenant"
              placeholder="Workspace ID"
            />
            <button>Open catalog</button>
          </form>
          <Link to="/workspace">Sign in to manage your apps →</Link>
        </section>
      </div>
    );
  return (
    <>
      <h1>API catalog</h1>
      <div className="catalog-search">
        <input
          placeholder="Search APIs"
          type="search"
          onChange={(e) => search(e.target.value)}
        />
        <a href={"/api/catalog/" + encodeURIComponent(tenant) + "/changes"}>
          Release history →
        </a>
      </div>
      {list.length > 0 &&
        !list.some((x) =>
          x.name.toLowerCase().includes(query.toLowerCase()),
        ) && <p>No matching APIs.</p>}
      {status ? (
        <p>{status}</p>
      ) : list.length ? (
        list
          .filter((x) => x.name.toLowerCase().includes(query.toLowerCase()))
          .map((entry, i) => (
            <article key={i}>
              <div>
                <strong>
                  {entry.name} · /{entry.slug}/v{entry.major}
                </strong>
                <p>{entry.description}</p>
                <Console api={entry} tenant={tenant} />
              </div>
              <Link to="/workspace">{entry.plan} · Subscribe</Link>
            </article>
          ))
      ) : (
        <section>
          <h2>No published APIs yet</h2>
          <Link to="/workspace">Sign in to manage your apps</Link>
        </section>
      )}
    </>
  );
}
