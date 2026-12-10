package com.jredis.persistence;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.io.*;
import static org.junit.jupiter.api.Assertions.*;
class JournalTest {
    @TempDir Path directory;
    @Test void replaysAndCheckpoints()throws Exception{
        try(Journal j=new Journal(directory,true)){assertNull(j.recover());j.append(new byte[]{1});j.append(new byte[]{2});}
        try(Journal j=new Journal(directory,true)){assertArrayEquals(new byte[]{2},j.recover());j.checkpoint(new byte[]{3});assertEquals(0,Files.size(directory.resolve("journal.jrl")));j.append(new byte[]{4});}
        try(Journal j=new Journal(directory,true)){assertArrayEquals(new byte[]{4},j.recover());}
    }
    @Test void recoversIncompleteTrailingRecord()throws Exception{
        try(Journal j=new Journal(directory,true)){j.recover();j.append(new byte[]{9});}
        long valid=Files.size(directory.resolve("journal.jrl"));Files.write(directory.resolve("journal.jrl"),new byte[]{0x4a,0x52},StandardOpenOption.APPEND);
        try(Journal j=new Journal(directory,true)){assertArrayEquals(new byte[]{9},j.recover());assertEquals(valid,Files.size(directory.resolve("journal.jrl")));}
    }
    @Test void refusesChecksumCorruption()throws Exception{
        try(Journal j=new Journal(directory,true)){j.recover();j.append(new byte[]{9});}
        Path path=directory.resolve("journal.jrl");byte[] data=Files.readAllBytes(path);data[data.length-1]^=1;Files.write(path,data);
        try(Journal j=new Journal(directory,true)){assertThrows(IOException.class,j::recover);}
    }
    @Test void preventsTwoWriters()throws Exception{try(Journal first=new Journal(directory,true)){assertThrows(IOException.class,()->new Journal(directory,true));}}
}
