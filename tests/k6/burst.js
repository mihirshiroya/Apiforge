import http from "k6/http";
import { Counter } from "k6/metrics";
const accepted = new Counter("accepted");
const limited = new Counter("limited");
export const options = {
  scenarios: { burst: { executor: "shared-iterations", vus: 20, iterations: 200 } },
  thresholds: __ENV.RATE_TEST ? {accepted:["count>=100","count<=101"],limited:["count>=99","count<=100"], http_req_failed:["rate==0"]} : { accepted: ["count==100"], limited: ["count==100"] },
};
export default function () {
  const port = __VU % 2 ? 8081 : 8083;
  const result = http.get("http://127.0.0.1:" + port + "/demo/v1/pets/7", {
    headers: { Host: __ENV.TENANT + ".localhost", "X-API-Key": __ENV.TEST_KEY },
    responseCallback: http.expectedStatuses(200,429),
  });
  accepted.add(result.status === 200 ? 1 : 0);
  limited.add(result.status === 429 && Number(result.headers["Retry-After"]) > 0 ? 1 : 0);
}
