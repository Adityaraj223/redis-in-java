package com.jredis.cli;
import com.jredis.client.*;
import com.jredis.protocol.Resp;
import java.io.*;
import java.util.*;

/** Interactive and one-shot command line client, with quoted arguments and local history. */
public final class Cli {
    public static void main(String[] args)throws Exception {
        String host="127.0.0.1";int port=6380,index=0;
        while(index<args.length&&args[index].startsWith("--")){
            String option=args[index++];if(index==args.length)throw new IllegalArgumentException("missing option value");
            switch(option){case "--host"->host=args[index++];case "--port"->port=Integer.parseInt(args[index++]);default->throw new IllegalArgumentException("unknown option "+option);}
        }
        try(JRedisClient client=new JRedisClient(host,port);Scanner scanner=new Scanner(System.in)){
            String password=System.getenv("JREDIS_PASSWORD");if(password!=null)client.command("AUTH",password);
            if(index<args.length){System.out.println(format(client.command(Arrays.copyOfRange(args,index,args.length)),0));return;}
            List<String> history=new ArrayList<>();
            System.out.println("Connected to JRedis. :help, :history, :complete prefix, EXIT");
            while(true){
                System.out.printf("%s:%d> ",host,port);if(!scanner.hasNextLine())break;String line=scanner.nextLine().strip();if(line.isEmpty())continue;
                if(line.equalsIgnoreCase("EXIT"))break;
                if(line.equals(":help")){System.out.println("Enter RESP2 commands, e.g. SET user:1 'Aditya Raj', GET user:1, INFO. Quotes and backslash escapes are supported. Use a raw RESP client for streaming Pub/Sub.");continue;}
                if(line.equals(":history")){for(int i=0;i<history.size();i++)System.out.println((i+1)+" "+history.get(i));continue;}
                if(line.startsWith(":complete ")){
                    Object response=client.command("COMMAND");String prefix=line.substring(10).toLowerCase(Locale.ROOT);
                    for(Object row:(List<?>)response){String command=Resp.text((byte[])((List<?>)row).getFirst());if(command.startsWith(prefix))System.out.println(command.toUpperCase(Locale.ROOT));}continue;
                }
                try{
                    List<String> parts=tokenize(line);String name=parts.getFirst().toUpperCase(Locale.ROOT);
                    if(name.contains("SUBSCRIBE")){System.out.println("Use redis-cli for streaming subscription mode; this CLI supports request/reply commands.");continue;}
                    if(!name.equals("AUTH"))history.add(line);
                    System.out.println(format(client.command(parts.toArray(String[]::new)),0));if(name.equals("QUIT"))break;
                }catch(IllegalArgumentException|JRedisException e){System.out.println("(error) "+e.getMessage());}
            }
        }
    }
    static List<String> tokenize(String line){
        List<String> result=new ArrayList<>();StringBuilder token=new StringBuilder();char quote=0;boolean escape=false,started=false;
        for(char c:line.toCharArray()){
            if(escape){token.append(switch(c){case 'n'->'\n';case 'r'->'\r';case 't'->'\t';default->c;});escape=false;started=true;}
            else if(c=='\\'){escape=true;started=true;}
            else if(quote!=0){if(c==quote)quote=0;else token.append(c);}
            else if(c=='\''||c=='"'){quote=c;started=true;}
            else if(Character.isWhitespace(c)){if(started){result.add(token.toString());token.setLength(0);started=false;}}
            else{token.append(c);started=true;}
        }
        if(quote!=0||escape)throw new IllegalArgumentException("unclosed quote or escape");if(started)result.add(token.toString());if(result.isEmpty())throw new IllegalArgumentException("empty command");return result;
    }
    static String format(Object value,int depth){
        if(value==null)return "(nil)";if(value==Resp.NullArray.INSTANCE)return "(nil transaction)";
        if(value instanceof Resp.Simple s)return s.value();if(value instanceof Resp.Error e)return "(error) "+e.value();
        if(value instanceof byte[] b)return '"'+Resp.text(b).replace("\n","\\n").replace("\r","\\r")+'"';
        if(value instanceof Long n)return "(integer) "+n;
        if(value instanceof List<?> list){if(list.isEmpty())return "(empty array)";StringBuilder out=new StringBuilder();for(int i=0;i<list.size();i++){if(i>0)out.append('\n');out.append("  ".repeat(depth)).append(i+1).append(") ").append(format(list.get(i),depth+1));}return out.toString();}
        return value.toString();
    }
}
