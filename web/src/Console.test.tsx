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
        examples: JSON.stringify({ "GET /pets/{id}": { "404.missing": "{}" } }),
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
    "404.missing",
    "JWT (requires gateway flag)",
  ])
    expect(page).toContain(sample);
  expect(page).not.toContain("apf_live_");
});
import { seed, Checklist } from "./Demo";
it("creates the demo plan after publication", async () => {
  const paths: string[] = [];
  const ids = ["tenant", "api", "version", null, "plan"];
  expect(
    await seed(async (path) => {
      paths.push(path);
      return ids.shift();
    }),
  ).toBe("tenant");
  expect(paths).toEqual([
    "",
    "/tenant/apis",
    "/tenant/apis/api/versions",
    "/tenant/versions/version/publish",
    "/tenant/plans",
  ]);
  expect(renderToStaticMarkup(<Checklist />)).toContain("test key");
});
