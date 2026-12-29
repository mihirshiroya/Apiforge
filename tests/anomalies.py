"""Exercise the production anomaly query with in-memory ClickHouse input only."""
import json
from pathlib import Path
from urllib.parse import urlencode
from urllib.request import Request, urlopen
from uuid import UUID

tenant = UUID(int=100)
end = 1800000000000
rows = []


def window(key, slot, count, owner=tenant):
    for index in range(count):
        status = 429 if index == 0 else 502 if index == 1 else 200
        rows.append(f"('{owner}','{UUID(int=key)}',{end - slot*300000 - 1},{status})")


for slot in range(1, 13):
    window(1, slot, 2)
    window(2, slot, 3)
window(1, 0, 8)  # sustained baseline, then a spike
window(2, 0, 8)  # below 3x
window(3, 0, 5)  # cold start
window(4, 0, 4)  # below minimum
window(5, 0, 25, UUID(int=101))
window(6, 1, 30)
window(6, 0, 10)  # above 3x, within historical variation
window(7, 13, 20)  # expired

sql = Path("backend/control-plane/src/main/resources/anomalies.sql").read_text()
fixture = "values('tenant_id UUID,key_id UUID,ts Int64,status UInt16'," + ",".join(rows) + ")"
assert sql.count("FROM request_events FINAL") == 1
sql = sql.replace("FROM request_events FINAL", "FROM " + fixture)
params = urlencode(dict(param_tenant=tenant, param_endMs=end, param_minimum=5, param_factor=3,
                        output_format_json_quote_64bit_integers=0))
request = Request("http://127.0.0.1:8123/?" + params, data=sql.encode(),
                  headers={"X-ClickHouse-User": "default", "X-ClickHouse-Key": "local-only"})
with urlopen(request, timeout=10) as response:
    findings = json.load(response)["data"]
assert [UUID(f["key_id"]).int for f in findings] == [1, 3], findings
assert findings[0]["average"] == 2 and findings[0]["deviation"] == 0
assert findings[0]["limited"] == 1 and findings[0]["errors"] == 1
assert findings[1]["average"] == 0
print("Anomaly query verified for baseline, spikes, cold start, noise and tenant scope")
