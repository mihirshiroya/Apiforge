import { Workspace } from "./Workspace";
import { Component, type ReactNode, useEffect, useState } from "react";
import { NavLink, Routes, Route } from "react-router-dom";

class Boundary extends Component<{ children: ReactNode }> {
  state = { failed: false };
  static getDerivedStateFromError() {
    return { failed: true };
  }
  render() {
    return this.state.failed ? (
      <p role="alert">
        Unable to display this page. <a href="/">Reopen catalog</a>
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
    <article>
      {name}
      <strong>{status}</strong>
    </article>
  );
}
export function App() {
  return (
    <>
      <header>
        <b>
          <span>⬡</span> APIForge
        </b>
        <NavLink to="/">Catalog</NavLink>
        <NavLink to="/workspace">Workspace</NavLink>
        <NavLink to="/status">Service status</NavLink>
      </header>
      <main>
        <small>DEVELOPER PORTAL</small>
        <Boundary>
          <Routes>
            <Route path="/workspace" element={<Workspace />} />
            <Route
              path="/"
              element={
                <>
                  <h1>API catalog</h1>
                  <section>
                    <span>⌘</span>
                    <h2>No published APIs yet</h2>
                    <p>
                      Published APIs and their documentation will appear here.
                    </p>
                  </section>
                </>
              }
            />
            <Route
              path="/status"
              element={
                <>
                  <h1>Service status</h1>
                  <Health name="Control plane" path="control" />
                  <Health name="Gateway" path="gateway" />
                  <Health name="Usage worker" path="worker" />
                </>
              }
            />
            <Route path="*" element={<h1>Page not found</h1>} />
          </Routes>
        </Boundary>
      </main>
    </>
  );
}
