package com.jredis.protocol;
import org.junit.jupiter.api.Test;
import java.io.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class RespTest {
    @Test void roundTripsEveryResponseType()throws Exception{
        List<Object> values=Arrays.asList(Resp.OK,new Resp.Error("ERR bad"),-7L,new byte[]{0,13,10,(byte)255},null,Resp.NullArray.INSTANCE,List.of("nested",1L));
        ByteArrayOutputStream out=new ByteArrayOutputStream();for(Object v:values)Resp.write(out,v);
        Resp.Reader reader=new Resp.Reader(new ByteArrayInputStream(out.toByteArray()),4096);
        assertEquals(Resp.OK,reader.read());assertEquals(new Resp.Error("ERR bad"),reader.read());assertEquals(-7L,reader.read());assertArrayEquals((byte[])values.get(3),(byte[])reader.read());assertNull(reader.read());assertEquals(Resp.NullArray.INSTANCE,reader.read());assertEquals(2,((List<?>)reader.read()).size());
    }
    @Test void fragmentedAndPipelinedRequests()throws Exception{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();Resp.write(bytes,Resp.command("SET","key","a\r\nb"));Resp.write(bytes,Resp.command("GET","key"));
        InputStream fragmented=new FilterInputStream(new ByteArrayInputStream(bytes.toByteArray())){@Override public int read(byte[] b,int off,int len)throws IOException{return super.read(b,off,Math.min(1,len));}};
        Resp.Reader reader=new Resp.Reader(fragmented,4096);assertEquals("SET",Resp.text(Resp.request(reader.read()).getFirst()));assertEquals("GET",Resp.text(Resp.request(reader.read()).getFirst()));
    }
    @Test void rejectsInvalidLengthsAndFrames(){for(String frame:List.of("$-2\r\n","*999999\r\n","$10000\r\n","?oops\r\n","$1\r\naXX",":x\r\n"))assertThrows(IOException.class,()->new Resp.Reader(new ByteArrayInputStream(Resp.bytes(frame)),100).read());}
    @Test void rejectsNullCommandArguments(){assertThrows(IOException.class,()->Resp.request(Arrays.asList(Resp.bytes("GET"),null)));}
    @Test void randomBinaryRoundTrips()throws Exception{Random r=new Random(19);for(int i=0;i<200;i++){byte[] b=new byte[r.nextInt(4096)];r.nextBytes(b);ByteArrayOutputStream out=new ByteArrayOutputStream();Resp.write(out,b);assertArrayEquals(b,(byte[])new Resp.Reader(new ByteArrayInputStream(out.toByteArray()),8192).read());}}
}
