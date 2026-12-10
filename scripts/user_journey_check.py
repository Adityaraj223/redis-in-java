"""Check a running unauthenticated local instance with isolated temporary keys."""
import json
import urllib.request
import uuid
from compatibility import Client

def main():
    prefix='journey:'+uuid.uuid4().hex+':'
    names={name:prefix+name for name in ('string','list','hash','set','zset','transaction')}
    results=[]
    client=Client(6380)
    observer=Client(6380)
    def check(name,condition):
        if not condition:raise AssertionError(name)
        results.append(name)
    try:
        status=json.load(urllib.request.urlopen('http://127.0.0.1:8080/api/status',timeout=5))
        check('Dashboard API is live',status['jredis_version']=='1.0.0')
        check('TCP connectivity',client.command('PING')==(b'+',b'PONG'))
        check('Choose existing logical database',client.command('SELECT',14)==(b'+',b'OK'))
        key=names['string']
        check('Create a string',client.command('SET',key,'customer-owned data')==(b'+',b'OK'))
        check('Read string',client.command('GET',key)==b'customer-owned data')
        check('Logical database isolation',observer.command('GET',key) is None)
        check('Update value',client.command('SET',key,'updated')==(b'+',b'OK') and client.command('GET',key)==b'updated')
        check('Search key',key.encode() in client.command('KEYS',prefix+'*'))
        scan=client.command('SCAN',0,'MATCH',prefix+'*','COUNT',100000)
        check('Scan key',key.encode() in scan[1])
        check('Set expiration',client.command('EXPIRE',key,60)==1)
        check('Inspect expiration',0<client.command('PTTL',key)<=60000)
        check('Remove expiration',client.command('PERSIST',key)==1 and client.command('TTL',key)==-1)
        check('Create list',client.command('RPUSH',names['list'],'one','two')==2)
        check('Read list',client.command('LRANGE',names['list'],0,-1)==[b'one',b'two'])
        check('Create hash',client.command('HSET',names['hash'],'name','Aditya')==1)
        check('Read hash',client.command('HGET',names['hash'],'name')==b'Aditya')
        check('Create set',client.command('SADD',names['set'],'Java','Database')==2)
        check('Set membership',client.command('SISMEMBER',names['set'],'Java')==1)
        check('Create sorted set',client.command('ZADD',names['zset'],10,'Aditya')==1)
        check('Sorted score',client.command('ZSCORE',names['zset'],'Aditya')==b'10')
        check('Wrong type rejected',client.command('GET',names['list'])[0]==b'-')
        client.command('MULTI');client.command('SET',names['transaction'],'1');client.command('INCR',names['transaction'])
        check('Transaction execution',client.command('EXEC')==[(b'+',b'OK'),2])
        check('Database index validation',client.command('SELECT',16)[0]==b'-')
        check('Remove temporary keys',client.command('DEL',*names.values())==6)
        check('Deleted data is absent',client.command('GET',key) is None)
        print(json.dumps({'passed':len(results),'checks':results,'database':14,'temporary_prefix':prefix,'cleaned_up':True},indent=2))
    finally:
        try:client.command('SELECT',14);client.command('DEL',*names.values())
        finally:client.close();observer.close()

if __name__=='__main__':main()
