import { Catalog } from "./Catalog";
import { Workspace } from "./Workspace";
import { Component, type ReactNode, useEffect, useState } from "react";
import { Shell } from "./Shell";
import { Overview } from "./Overview";
import { useLocation, Routes, Route } from "react-router-dom";

class Boundary extends Component<{ children: ReactNode }> {
  state = { failed: false };
  static getDerivedStateFromError() {
    return { failed: true };
  }
  render() {
    return this.state.failed ? (
      <p role="alert">
        Unable to display this page. <a href="/catalog">Reopen catalog</a>
      </p>
    ) : (
      this.props.children
    );
  }
}
function Health({ name, path }: { name: string; path: string }) {
  const [status, set] = useState("Checking…");
  useEffect(() => {
    const controller = new AbortController();
    fetch("/health/" + path, { signal: controller.signal })
      .then((r) => r.json())
      .then((data) => set(data.status === "UP" ? "Online" : "Unavailable"))
      .catch(() => {
        if (!controller.signal.aborted) set("Unavailable");
      });
    return () => controller.abort();
  }, [path]);
  return (
    <article className="health">
      {name}
      <strong className={status === "Online" ? "online" : "offline"}>
        {status}
      </strong>
    </article>
  );
}
export function App() {
  const loc = useLocation();
  return (
    <Shell>
      <Boundary>
        <Routes>
          <Route path="/workspace" element={<Workspace />} />
          <Route path="/catalog" element={<Catalog />} />
          <Route
            path="/"
            element={
              <>
                {!loc.search && <Overview />}
                <Catalog />
              </>
            }
          />
          <Route
            path="/status"
            element={
              <>
                <h1>Service status</h1>
                <p>Current availability of APIForge services.</p>
                <Health name="Control plane" path="control" />
                <Health name="Gateway" path="gateway" />
                <Health name="Usage worker" path="worker" />
              </>
            }
          />
          <Route path="*" element={<h1>Page not found</h1>} />
        </Routes>
      </Boundary>
    </Shell>
  );
}
