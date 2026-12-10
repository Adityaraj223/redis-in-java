package com.jredis.persistence;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.zip.CRC32C;
import static java.nio.file.StandardOpenOption.*;

/** Checksummed full-state write-ahead frames. Intentionally favors simplicity over write throughput. */
public final class Journal implements AutoCloseable {
    private static final int MAGIC=0x4a524c31, MAX=256*1024*1024;
    private final Path directory, logPath, snapshotPath;
    private final FileChannel lockChannel;
    private final java.nio.channels.FileLock lock;
    private FileChannel log;
    private final boolean sync;
    private long recoveredFrames;
    public Journal(Path directory,boolean sync) throws IOException {
        this.directory=directory;this.sync=sync;Files.createDirectories(directory);
        logPath=directory.resolve("journal.jrl");snapshotPath=directory.resolve("snapshot.jrs");
        lockChannel=FileChannel.open(directory.resolve("LOCK"),CREATE,WRITE);
        try { lock=lockChannel.tryLock(); if(lock==null)throw new IOException("data directory is already in use"); }
        catch(Exception e){lockChannel.close();throw new IOException("cannot lock data directory",e);}
        try{log=FileChannel.open(logPath,CREATE,READ,WRITE);}catch(IOException e){lock.release();lockChannel.close();throw e;}
    }
    public synchronized byte[] recover() throws IOException {
        byte[] image=null;
        if(Files.exists(snapshotPath)) {
            try(FileChannel snapshot=FileChannel.open(snapshotPath,READ)){image=readFrame(snapshot,false);if(image==null||snapshot.position()!=snapshot.size())throw new IOException("invalid snapshot");}
        }
        log.position(0);long valid=0;
        while(log.position()<log.size()) {
            byte[] frame=readFrame(log,true);
            if(frame==null){log.truncate(valid);break;}
            image=frame;valid=log.position();recoveredFrames++;
        }
        log.position(log.size());return image;
    }
    public synchronized long recoveredFrames(){return recoveredFrames;}
    public synchronized void append(byte[] image) throws IOException {writeFrame(log,image);if(sync)log.force(true);}
    public synchronized void checkpoint(byte[] image) throws IOException {
        Path temp=directory.resolve("snapshot.tmp");
        try(FileChannel out=FileChannel.open(temp,CREATE,TRUNCATE_EXISTING,WRITE)){writeFrame(out,image);out.force(true);}
        // Refuse checkpoint on a filesystem without atomic replacement; leave the journal intact.
        Files.move(temp,snapshotPath,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        log.truncate(0);log.position(0);log.force(true);
    }
    private static void writeFrame(FileChannel out,byte[] payload) throws IOException {
        if(payload.length>MAX)throw new IOException("state image exceeds 256 MiB persistence limit");
        CRC32C crc=new CRC32C();crc.update(payload);
        ByteBuffer head=ByteBuffer.allocate(12).putInt(MAGIC).putInt(payload.length).putInt((int)crc.getValue());head.flip();
        while(head.hasRemaining())out.write(head);
        ByteBuffer body=ByteBuffer.wrap(payload);while(body.hasRemaining())out.write(body);
    }
    private static byte[] readFrame(FileChannel in,boolean allowTruncatedTail) throws IOException {
        ByteBuffer head=ByteBuffer.allocate(12);
        if(!fill(in,head)){if(allowTruncatedTail)return null;throw new EOFException("truncated snapshot header");}
        head.flip();int magic=head.getInt(),n=head.getInt(),checksum=head.getInt();
        if(magic!=MAGIC||n<0||n>MAX)throw new IOException("corrupt journal header");
        if(in.size()-in.position()<n){if(allowTruncatedTail)return null;throw new EOFException("truncated snapshot body");}
        ByteBuffer body=ByteBuffer.allocate(n);if(!fill(in,body))throw new EOFException();
        CRC32C crc=new CRC32C();crc.update(body.array());if((int)crc.getValue()!=checksum)throw new IOException("journal checksum mismatch");
        return body.array();
    }
    private static boolean fill(FileChannel in,ByteBuffer buffer)throws IOException{while(buffer.hasRemaining())if(in.read(buffer)<0)return false;return true;}
    @Override public synchronized void close() throws IOException {try{log.force(true);log.close();}finally{lock.release();lockChannel.close();}}
}
