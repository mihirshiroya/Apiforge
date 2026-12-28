import { it, expect } from "vitest";
import { renderToStaticMarkup } from "react-dom/server";
import { Console } from "./Console";
it("lists the operation and language examples without embedding a key", () => {
  const page = renderToStaticMarkup(
    <Console
      tenant="example"
      api={{
        major: 1,
        operations: '["GET /pets/{id}"]',
        slug: "pets",
        spec: "openapi: 3.0.3",
      }}
    />,
  );
  for (const sample of [
    "curl",
    "fetch(",
    "HttpRequest",
    "requests.request",
    "/pets/v1/pets/{id}",
    "Download OpenAPI",
  ])
    expect(page).toContain(sample);
  expect(page).not.toContain("apf_live_");
});
