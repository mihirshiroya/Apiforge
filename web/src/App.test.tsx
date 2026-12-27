import { it, expect } from "vitest";
import { renderToStaticMarkup } from "react-dom/server";
import { MemoryRouter } from "react-router-dom";
import { App } from "./App";
it.each([
  ["/", "Choose a workspace"],
  ["/status", "Usage worker"],
  ["/missing", "Page not found"],
])("renders %s", (path, title) =>
  expect(
    renderToStaticMarkup(
      <MemoryRouter initialEntries={[path]}>
        <App />
      </MemoryRouter>,
    ),
  ).toContain(title),
);
