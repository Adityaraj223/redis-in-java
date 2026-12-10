package com.jredis.cli;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class CliTest {
    @Test void parsesQuotedAndEmptyValues(){assertEquals(List.of("SET","k","Aditya Raj"),Cli.tokenize("SET k 'Aditya Raj'"));assertEquals(List.of("SET","k",""),Cli.tokenize("SET k \"\""));assertThrows(IllegalArgumentException.class,()->Cli.tokenize("SET k 'unfinished"));}
}
