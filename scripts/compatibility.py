"""Deterministic RESP compatibility sample. Requires JRedis and a separate reference Redis."""
import argparse
import socket
import uuid

class Client:
    def __init__(self, port):
        self.socket=socket.create_connection(('127.0.0.1',port),timeout=5)
        self.stream=self.socket.makefile('rb')
    def read(self):
        marker=self.stream.read(1)
        if not marker: raise EOFError('server disconnected')
        line=self.stream.readline()
        if not line.endswith(b'\r\n'): raise ValueError('invalid RESP')
        line=line[:-2]
        if marker in (b'+',b'-'): return (marker,line)
        if marker==b':': return int(line)
        if marker==b'$':
            n=int(line)
            if n==-1:return None
            value=self.stream.read(n)
            if len(value)!=n or self.stream.read(2)!=b'\r\n':raise ValueError('truncated bulk')
            return value
        if marker==b'*':
            n=int(line)
            return None if n==-1 else [self.read() for _ in range(n)]
        raise ValueError('invalid RESP marker')
    def command(self,*args):
        parts=[a if isinstance(a,bytes) else str(a).encode() for a in args]
        self.socket.sendall(b'*%d\r\n'%len(parts)+b''.join(b'$%d\r\n'%len(b)+b+b'\r\n' for b in parts))
        return self.read()
    def close(self):self.stream.close();self.socket.close()

def main():
    parser=argparse.ArgumentParser();parser.add_argument('--jredis-port',type=int,default=6380);parser.add_argument('--redis-port',type=int,default=6379);args=parser.parse_args()
    clients=[];prefix='compat:'+uuid.uuid4().hex+':'
    keys=[prefix+s for s in ('string','list','hash','set','sorted','missing')]
    k,l,h,s,z,m=keys
    commands=[('PING',),('SET',k,b'\x00\r\n\xff'),('GET',k),('STRLEN',k),('SET',k,'10'),('INCR',k),('DECRBY',k,'2'),('SET',k,'no','NX'),('LPUSH',l,'a','b'),('RPUSH',l,'c'),('LRANGE',l,'0','-1'),('LINDEX',l,'-1'),('LPOP',l),('HSET',h,'f','2'),('HINCRBY',h,'f','3'),('HGET',h,'f'),('HEXISTS',h,'f'),('SADD',s,'a','b','a'),('SISMEMBER',s,'b'),('SCARD',s),('ZADD',z,'1','b','1','a'),('ZRANGE',z,'0','-1','WITHSCORES'),('ZRANK',z,'a'),('ZSCORE',z,'a'),('GET',m),('TTL',m),('PERSIST',k),('EXISTS',k,k,m),('MULTI',),('SET',k,'41'),('INCR',k),('EXEC',),('GET',k),('DEL',*keys)]
    try:
        clients=[Client(args.jredis_port),Client(args.redis_port)]
        for command in commands:
            actual,reference=[client.command(*command) for client in clients]
            if actual!=reference:raise AssertionError(f'{command[0]} differs: JRedis={actual!r}, Redis={reference!r}')
        print(f'PASS: {len(commands)} deterministic commands matched the Redis reference')
    finally:
        for client in clients:
            try:client.command('DEL',*keys)
            finally:client.close()
if __name__=='__main__':main()
