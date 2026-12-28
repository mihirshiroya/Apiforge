import http from 'k6/http'
export const options = {
 scenarios: { steady: {executor:'constant-arrival-rate',rate:Number(__ENV.RATE||2000),timeUnit:'1s',duration:__ENV.DURATION||'60s',preAllocatedVUs:100,maxVUs:500}},
 thresholds:{http_req_duration:['p(95)<15','p(99)<40'],http_req_failed:['rate<0.001'],dropped_iterations:['count==0']}
}
export default function(){
 http.get("http://127.0.0.1:8081/demo/v1/pets/7",{headers:{Host:__ENV.TENANT+".localhost","X-API-Key":__ENV.TEST_KEY}})
}
