import specification from "../../tests/demo.yaml?raw";
import type { request } from "./Workspace";
export async function seed(send: typeof request) {
  const tenant = await send("", { name: "Pet directory demo" });
  const base = "/" + tenant;
  const api = await send(base + "/apis", {
    name: "Pet directory",
    slug: "directory",
    description: "Find a pet by ID",
    visibility: "PRIVATE",
  });
  const version = await send(base + "/apis/" + api + "/versions", {
    major: 1,
    upstream: "https://mock.apiforge.test",
    specification,
  });
  await send(base + "/versions/" + version + "/publish", {});
  await send(base + "/plans", {
    version,
    name: "Sandbox",
    approval: false,
    rate: 2,
    burst: 4,
    quota: 100,
  });
  return tenant;
}
export function Checklist() {
  return (
    <details>
      <summary>Make your first API call</summary>
      <ol>
        <li>
          Create a workspace and publish a version with a plan, or create the
          local demo workspace.
        </li>
        <li>Register a developer app and subscribe to its plan.</li>
        <li>Issue a test key for the sandbox and copy it immediately.</li>
        <li>
          Open the console, select GET, enter a pet ID and send the request.
          Save the request ID to find it in the logs.
        </li>
      </ol>
    </details>
  );
}
