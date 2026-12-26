package com.seatrush.waitingroom;

import java.util.List;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * Atomic waiting-room operations. Keys, all in one hash slot:
 * 1 queue (zset user -> arrival number), 2 active (zset user -> session expiry), 3 seen (zset user -> last poll),
 * 4 session ids (hash), 5 join times (hash), 6 token bucket (hash), 7 stats (hash), 8 arrival counter.
 */
@SuppressWarnings("rawtypes")
final class WaitingRoomScripts {
    private WaitingRoomScripts() {}

    /** ARGV: user, now. Joining twice keeps the original place. */
    static final RedisScript<Long> JOIN = RedisScript.of("""
            local expiry = redis.call('ZSCORE', KEYS[2], ARGV[1])
            if expiry and tonumber(expiry) > tonumber(ARGV[2]) then return 0 end
            redis.call('ZREM', KEYS[2], ARGV[1])
            redis.call('HDEL', KEYS[4], ARGV[1])
            if not redis.call('ZSCORE', KEYS[1], ARGV[1]) then
              redis.call('ZADD', KEYS[1], redis.call('INCR', KEYS[8]), ARGV[1])
              redis.call('HSET', KEYS[5], ARGV[1], ARGV[2])
            end
            redis.call('ZADD', KEYS[3], ARGV[2], ARGV[1])
            return 1""", Long.class);

    /**
     * ARGV: user, now, session ttl, candidate session id. Polling is the heartbeat. The first poll after admission
     * claims the session and extends it from the short claim window to its full length, once.
     * Returns state, position, queue length, active, expiry, session id, admissions in the last minute, waited.
     */
    static final RedisScript<List> STATUS = RedisScript.of("""
            local user, now = ARGV[1], tonumber(ARGV[2])
            local recent = 0
            local bucket = math.floor(now / 10000)
            for i = 0, 5 do recent = recent + tonumber(redis.call('GET', KEYS[7] .. ':' .. (bucket - i)) or '0') end
            local waiting = redis.call('ZCARD', KEYS[1])
            local active = redis.call('ZCOUNT', KEYS[2], now, '+inf')
            local expiry = tonumber(redis.call('ZSCORE', KEYS[2], user) or '0')
            if expiry > now then
              local session = redis.call('HGET', KEYS[4], user)
              if not session then
                session = ARGV[4]
                expiry = now + tonumber(ARGV[3])
                redis.call('HSET', KEYS[4], user, session)
                redis.call('ZADD', KEYS[2], expiry, user)
              end
              return {'ADMITTED', '0', tostring(waiting), tostring(active), string.format('%.0f', expiry), session, tostring(recent), '0'}
            end
            local rank = redis.call('ZRANK', KEYS[1], user)
            if not rank then return {'NONE', '0', tostring(waiting), tostring(active), '0', '', tostring(recent), '0'} end
            redis.call('ZADD', KEYS[3], now, user)
            local waited = now - tonumber(redis.call('HGET', KEYS[5], user) or ARGV[2])
            return {'WAITING', tostring(rank + 1), tostring(waiting), tostring(active), '0', '', tostring(recent), string.format('%.0f', waited)}
            """, List.class);

    /**
     * ARGV: now, disconnect-after, rate per minute, max active, claim window.
     * Drops lapsed sessions and silent waiters, then admits from the head within both the rate and the capacity.
     */
    static final RedisScript<Long> ADMIT = RedisScript.of("""
            local now = tonumber(ARGV[1])
            for _, u in ipairs(redis.call('ZRANGEBYSCORE', KEYS[2], '-inf', now, 'LIMIT', 0, 1000)) do
              redis.call('ZREM', KEYS[2], u); redis.call('HDEL', KEYS[4], u)
            end
            for _, u in ipairs(redis.call('ZRANGEBYSCORE', KEYS[3], '-inf', now - tonumber(ARGV[2]), 'LIMIT', 0, 1000)) do
              redis.call('ZREM', KEYS[1], u); redis.call('ZREM', KEYS[3], u); redis.call('HDEL', KEYS[5], u)
            end
            local perMs = tonumber(ARGV[3]) / 60000
            local burst = math.max(1, perMs * 1000)
            local tokens = tonumber(redis.call('HGET', KEYS[6], 'tokens') or burst)
            local last = tonumber(redis.call('HGET', KEYS[6], 'at') or now)
            tokens = math.min(burst, tokens + math.max(0, now - last) * perMs)
            local active = redis.call('ZCARD', KEYS[2])
            local n = math.min(math.floor(tokens), tonumber(ARGV[4]) - active, redis.call('ZCARD', KEYS[1]))
            if n > 0 then
              local popped = redis.call('ZPOPMIN', KEYS[1], n)
              for i = 1, #popped, 2 do
                local u = popped[i]
                redis.call('ZADD', KEYS[2], now + tonumber(ARGV[5]), u)
                redis.call('ZREM', KEYS[3], u)
                local joined = tonumber(redis.call('HGET', KEYS[5], u) or now)
                redis.call('HDEL', KEYS[5], u)
                redis.call('HINCRBYFLOAT', KEYS[7], 'waitedMs', now - joined)
              end
              tokens = tokens - n
              redis.call('HINCRBY', KEYS[7], 'admitted', n)
              local counter = KEYS[7] .. ':' .. math.floor(now / 10000)
              redis.call('INCRBY', counter, n); redis.call('EXPIRE', counter, 120)
              if active + n > tonumber(redis.call('HGET', KEYS[7], 'peakActive') or '0') then
                redis.call('HSET', KEYS[7], 'peakActive', active + n)
              end
            else
              n = 0
            end
            redis.call('HSET', KEYS[6], 'tokens', tostring(tokens), 'at', string.format('%.0f', now))
            return n""", Long.class);

    /** ARGV: user. */
    static final RedisScript<Long> LEAVE = RedisScript.of("""
            redis.call('ZREM', KEYS[1], ARGV[1]); redis.call('ZREM', KEYS[3], ARGV[1])
            redis.call('HDEL', KEYS[4], ARGV[1]); redis.call('HDEL', KEYS[5], ARGV[1])
            return redis.call('ZREM', KEYS[2], ARGV[1])""", Long.class);
}
