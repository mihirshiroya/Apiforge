-- Both keys share a subscription hash tag for Redis Cluster.
local rate, cap, quota = tonumber(ARGV[1]), tonumber(ARGV[2]), tonumber(ARGV[3])
local t = redis.call('TIME')
local now = t[1]*1000 + math.floor(t[2]/1000)
local bucket = redis.call('HMGET', KEYS[1], 'tokens','ts')
local tokens = math.min(cap, (tonumber(bucket[1]) or cap) + math.max(0,now-(tonumber(bucket[2]) or now))*rate/1000)
local used = tonumber(redis.call('GET',KEYS[2]) or '0')
local retry = 0
if used >= quota and ARGV[4]=='false' then
  retry = math.max(1,tonumber(ARGV[5])-tonumber(t[1]))
elseif tokens < 1 then
  retry = math.ceil((1-tokens)/rate)
else
  tokens = tokens-1
  used = redis.call('INCR',KEYS[2])
  redis.call('EXPIREAT',KEYS[2],tonumber(ARGV[5])+86400)
end
redis.call('HSET',KEYS[1],'tokens',tokens,'ts',now)
redis.call('PEXPIRE',KEYS[1],math.ceil(2000*cap/rate))
return math.floor(tokens)..':'..used..':'..retry
