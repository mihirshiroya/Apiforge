import { useState, useEffect, useRef, type ReactNode } from "react";
import { Link, useLocation } from "react-router-dom";
import {
  LayoutGrid,
  Boxes,
  BookOpen,
  Activity,
  KeyRound,
  Users,
  ChartNoAxesCombined,
  Search,
  ChevronRight,
  Sun,
  Moon,
  PanelLeft,
  Layers,
  Radio,
  UserRound,
  FileText,
  Wallet,
  AppWindow,
  Settings2,
} from "lucide-react";
const groups = [
  {
    name: "Platform",
    items: [
      ["Overview", "/", LayoutGrid],
      ["Catalog", "/catalog", BookOpen],
      ["Service status", "/status", Radio],
    ],
  },
  {
    name: "Resources",
    items: [
      ["API registry", "/workspace#registry", Boxes],
      ["Developer apps", "/workspace#apps", AppWindow],
      ["Subscriptions", "/workspace#subscriptions", Layers],
      ["API keys", "/workspace#keys", KeyRound],
    ],
  },
  {
    name: "Workspace",
    items: [
      ["Analytics", "/workspace#analytics", ChartNoAxesCombined],
      ["Request logs", "/workspace#logs", FileText],
      ["Billing", "/workspace#billing", Wallet],
      ["Team & access", "/workspace#members", Users],
      ["Settings", "/workspace", Settings2],
    ],
  },
] as const;
export function Shell({ children }: { children: ReactNode }) {
  const location = useLocation(),
    path = location.pathname + location.hash;
  const items = groups.flatMap(
    (g) => [...g.items] as Array<readonly [string, string, typeof Activity]>,
  );
  const current = location.search.includes("tenant=")
    ? "Catalog"
    : (items.find((i) => i[1] === path)?.[0] ?? "Workspace");
  const [dark, theme] = useState(false),
    [collapsed, toggle] = useState(false),
    [query, search] = useState("");
  const input = useRef<HTMLInputElement>(null);
  useEffect(() => {
    theme(localStorage.getItem("forge-theme") === "dark");
    function key(e: KeyboardEvent) {
      if ((e.ctrlKey || e.metaKey) && e.key === "k") {
        e.preventDefault();
        input.current?.focus();
      }
      if (e.key === "Escape") {
        search("");
        input.current?.blur();
      }
    }
    window.addEventListener("keydown", key);
    return () => window.removeEventListener("keydown", key);
  }, []);
  useEffect(() => {
    search("");
    if (window.innerWidth <= 980) toggle(false);
    window.scrollTo(0, 0);
    const id = location.hash.slice(1);
    if (!id) return;
    function focus() {
      const el = document.getElementById(id);
      if (!el) return false;
      if (el instanceof HTMLDetailsElement) el.open = true;
      if (el.getBoundingClientRect().top > innerHeight) el.scrollIntoView();
      return true;
    }
    if (focus()) return;
    const observer = new MutationObserver(() => {
      if (focus()) observer.disconnect();
    });
    observer.observe(document.body, { childList: true, subtree: true });
    return () => observer.disconnect();
  }, [location]);
  return (
    <div
      className={
        "shell" + (dark ? " dark" : "") + (collapsed ? " collapsed" : "")
      }
    >
      <aside>
        <div className="rail">
          <Link to="/" className="logo" aria-label="APIForge home">
            <Layers />
          </Link>
          {items.map(([name, url, Icon]) => (
            <Link
              key={url}
              title={name}
              aria-label={"Shortcut for " + name}
              className={current === name ? "chosen" : ""}
              to={url}
            >
              <Icon />
            </Link>
          ))}
        </div>
        <nav>
          <div className="brand">
            APIFORGE{" "}
            <button
              aria-label="Collapse navigation"
              onClick={() => toggle(!collapsed)}
            >
              <PanelLeft />
            </button>
          </div>
          {groups.map((g) => (
            <div key={g.name}>
              <small>{g.name}</small>
              {g.items.map(([name, url]) => (
                <Link
                  key={url}
                  className={current === name ? "chosen" : ""}
                  to={url}
                >
                  {name}
                </Link>
              ))}
            </div>
          ))}
        </nav>
      </aside>
      <div className="canvas">
        <header>
          <button
            aria-label="Toggle navigation"
            onClick={() => toggle(!collapsed)}
          >
            <PanelLeft />
          </button>
          <Link className="mobile-logo" to="/" aria-label="Overview">
            <Layers />
          </Link>
          <div className="crumb">
            <LayoutGrid /> Workspace <ChevronRight />
            <span>{current}</span>
          </div>
          <div className="search">
            <Search />
            <input
              ref={input}
              placeholder="Search…"
              aria-label="Search navigation"
              value={query}
              onChange={(e) => search(e.target.value)}
            />
            <kbd>⌘ K</kbd>
            <div>
              {items
                .filter(([name]) =>
                  name.toLowerCase().includes(query.trim().toLowerCase()),
                )
                .map(([name, url, Icon]) => (
                  <Link
                    key={url}
                    to={url}
                    onClick={() => input.current?.blur()}
                  >
                    <Icon />
                    {name}
                  </Link>
                ))}
              <p>No matching pages</p>
            </div>
          </div>
          <button
            aria-label="Switch color theme"
            onClick={() => {
              theme(!dark);
              localStorage.setItem("forge-theme", dark ? "light" : "dark");
            }}
          >
            {dark ? <Sun /> : <Moon />}
          </button>
          <Link to="/workspace" title="Account">
            <UserRound />
          </Link>
        </header>
        <main>{children}</main>
      </div>
    </div>
  );
}
