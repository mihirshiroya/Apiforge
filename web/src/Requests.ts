export function queryString(fields: FormData) {
  const keys = fields.getAll("queryName");
  const values = fields.getAll("queryValue");
  const params = new URLSearchParams();
  keys.forEach((k, i) => {
    const name = String(k).trim();
    if (name) params.append(name, String(values[i] ?? ""));
  });
  return params.size ? "?" + params.toString() : "";
}

export function collection(
  name: string,
  baseUrl: string,
  operations: string[],
  examples: Record<string, Record<string, string>>,
) {
  const params = new Set<string>();
  const item = operations.flatMap((op) => {
    const [method, path] = op.split(" ");
    if (
      !/^(GET|HEAD|POST|PUT|PATCH|DELETE|OPTIONS|TRACE)$/.test(method) ||
      !/^\/(?:[A-Za-z0-9._~/-]|\{[\w.-]+\})*$/.test(path) ||
      path.includes("..")
    )
      return [];
    const url =
      "{{baseUrl}}" +
      path.replace(/\{([\w.-]+)\}/g, (_, key) => {
        const variable = "path_" + key;
        params.add(variable);
        return "{{" + variable + "}}";
      });
    const scenarios = Object.keys(examples[op] ?? {})
      .filter((s) => /^[245]\d\d\.[\w.-]+$/.test(s))
      .sort();
    return ["", ...scenarios].map((s) => ({
      name: s ? op + " · " + s : op,
      request: {
        method,
        url,
        header: [
          { key: "X-API-Key", value: "{{apiKey}}" },
          { key: "Accept", value: "application/json" },
          ...(s ? [{ key: "X-Forge-Example", value: s }] : []),
        ],
      },
    }));
  });
  return {
    info: {
      name,
      schema:
        "https://schema.getpostman.com/json/collection/v2.1.0/collection.json",
    },
    variable: [
      { key: "baseUrl", value: baseUrl },
      { key: "apiKey", value: "" },
      ...Array.from(params, (key) => ({ key, value: "" })),
    ],
    item,
  };
}
