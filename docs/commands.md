# Command compatibility

JRedis implements a documented RESP2 subset, not the complete Redis command/option surface. Send commands as RESP arrays of bulk strings. Bare inline command requests, RESP3 HELLO, Lua, modules, streams, blocking lists and cluster commands are unsupported.

| Family | Implemented commands | Scope / limitations |
|---|---|---|
| Server | PING, ECHO, INFO, SELECT, DBSIZE, FLUSHDB, FLUSHALL, COMMAND, QUIT | INFO section argument accepted but returns all JRedis metrics; COMMAND provides basic six-field engine metadata only; flush commands synchronous; 16 databases |
| Strings | SET, GET, MSET, MGET, SETNX, SETEX, GETSET, APPEND, STRLEN, INCR, DECR, INCRBY, DECRBY | SET supports NX, XX, EX, PX, KEEPTTL; no GET/EXAT/PXAT options; APPEND caps resulting string at 16 MiB; signed 64-bit arithmetic checked |
| Keys | DEL, EXISTS, KEYS, SCAN, TYPE, RENAME, RANDOMKEY | KEYS and SCAN MATCH use byte globs; SCAN COUNT 1..100000, no TYPE option, educational sorted offset cursor without Redis mutation guarantees |
| Expiration | EXPIRE, PEXPIRE, EXPIREAT, TTL, PTTL, PERSIST | No NX/XX/GT/LT modifiers or PEXPIREAT; TTL truncates to whole seconds; missing = -2, persistent = -1 |
| Lists | LPUSH, RPUSH, LPOP, RPOP, LLEN, LRANGE, LINDEX, LSET | LPOP/RPOP single element only; negative indexes and inclusive ranges |
| Hashes | HSET, HGET, HGETALL, HDEL, HEXISTS, HKEYS, HVALS, HLEN, HINCRBY | Multi-field HSET supported; signed 64-bit field increments |
| Sets | SADD, SREM, SMEMBERS, SISMEMBER, SCARD, SUNION, SINTER, SDIFF | Member order unspecified; no STORE variants |
| Sorted sets | ZADD, ZREM, ZSCORE, ZRANGE, ZRANK, ZCARD, ZINCRBY | ZADD score/member pairs only; ZRANGE rank indexes plus optional WITHSCORES; no REV/BYSCORE/BYLEX/LIMIT or ZADD modifiers; ascending score with unsigned binary tie-break |
| Transactions | MULTI, EXEC, DISCARD, WATCH, UNWATCH | Atomic execution, runtime errors do not roll back other commands; invalid names/arities dirty the queue; queue limited to 1024 commands / 4 MiB; UNWATCH is applied immediately even inside MULTI |
| Messaging | PUBLISH, SUBSCRIBE, UNSUBSCRIBE, PSUBSCRIBE, PUNSUBSCRIBE | At-most-once; no durable history, no MULTI support; slow consumers disconnected; patterns support *, ?, ranges, classes and escapes |
| Security | AUTH | AUTH password or AUTH default password; optional AUTH reader password; two roles rather than Redis ACL DSL |
| Persistence | SAVE, BGREWRITEAOF | Custom state checkpoint and journal compaction; both synchronous; unavailable in MULTI or without persistence; not Redis formats |

RESP types: simple string for OK/PONG/QUEUED/TYPE; signed integer for counts; bulk string for values; null bulk for absent values; arrays for collections; null array for an optimistic EXEC conflict; error for invalid input, wrong type, overflow, quota or persistence failure. Empty aggregate values are removed after their last element is deleted. MGET returns null for missing and non-string keys. DEL counts distinct existing keys; EXISTS counts matching arguments, including duplicates.

SET replaces a value of any type and clears TTL unless KEEPTTL is specified. Numeric/string appends preserve an existing TTL. RENAME preserves the source deadline and overwrites the target. Nonpositive EXPIRE durations remove the key; SET EX/PX durations must be positive. All persistence timestamps are absolute.

CLI local commands: `:help`, `:history`, `:complete PREFIX`, `EXIT`. History is kept only for the current session and excludes AUTH. This release uses explicit completion lookup, not keyboard Tab completion. The CLI's request/reply loop does not implement subscription streaming; use redis-cli or a raw RESP socket. The dashboard also rejects connection-scoped commands because each HTTP command has a new Session.

## Reference testing

`scripts/compatibility.py` uses only Python’s standard library and compares a representative deterministic subset against an independent Redis reference. It never uses Redis as JRedis storage. Both servers must be available; it writes unique prefixed keys and cleans them up without FLUSHDB.

```sh
docker run --rm -d --name jredis-reference -p 127.0.0.1:6379:6379 redis:7-alpine
python scripts/compatibility.py --jredis-port 6380 --redis-port 6379
docker stop jredis-reference
```

Redis reference comparison is not a full compatibility certification and was not run on this machine because Docker/Redis were unavailable. The JUnit suite tests the implementation locally without a reference service. Platform/virtual thread versus NIO and Redis throughput comparisons have not been measured.
