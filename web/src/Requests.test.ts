import { it, expect } from "vitest";
import { collection, queryString } from "./Requests";

it("encodes repeated, blank and reserved query values in order", () => {
  const form = new FormData();
  expect(queryString(form)).toBe("");
  for (const v of ["red & blue", "+x=#", ""]) {
    form.append("queryName", "tag");
    form.append("queryValue", v);
  }
  form.append("key", "private-key");
  expect(queryString(form)).toBe("?tag=red+%26+blue&tag=%2Bx%3D%23&tag=");
});

it("creates reusable path variables and sandbox requests without exporting example bodies", () => {
  const doc = collection(
    "Pets",
    "https://example.org/v1",
    ["GET /pets/{id}", "PUT /pets/{id}", "GET /../private", "GET /{{apiKey}}"],
    { "GET /pets/{id}": { "404.missing": "sensitive" } },
  );
  expect(doc.item).toHaveLength(3);
  expect(doc.variable.map((v) => v.key)).toEqual([
    "baseUrl",
    "apiKey",
    "path_id",
  ]);
  expect(doc.item[0].request.url).toBe("{{baseUrl}}/pets/{{path_id}}");
  expect(doc.item[1].request.header).toContainEqual({
    key: "X-Forge-Example",
    value: "404.missing",
  });
  expect(doc.item[2].request.method).toBe("PUT");
  expect(JSON.stringify(doc)).not.toContain("sensitive");
});
