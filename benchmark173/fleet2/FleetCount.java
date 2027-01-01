import jdk.internal.org.objectweb.asm.*;
import jdk.internal.org.objectweb.asm.tree.*;
import java.nio.file.*;
public class FleetCount implements Opcodes {
 public static void main(String[] args)throws Exception{
    Path dir=Paths.get(args[0]);
    try(var zip=new java.util.zip.ZipFile(args[1])){
      for(String id:new String[]{"ShipProbe","Probe"}){
        String n="bench105/"+id+".class";
        var node=new ClassNode();
        new ClassReader(zip.getInputStream(zip.getEntry(n))).accept(node,0);
        int edits=0, checks=0;
        for(var m:node.methods){
          if(id.equals("ShipProbe")&&!m.name.equals("reloaded"))continue;
          if(id.equals("Probe") && m.name.equals("post")){
             boolean next=false,owner=false;
             for(var x:m.instructions.toArray()){
                if(x instanceof MethodInsnNode c && c.owner.endsWith("/Controller") && c.name.equals("running") && checks==0)next=true;
                if(x instanceof InvokeDynamicInsnNode d && d.desc.equals("(IJJII)Ljava/lang/String;") && d.bsmArgs[0].toString().startsWith("island owner"))owner=true;
                if((next||owner) && x instanceof MethodInsnNode c && c.name.equals("check") && c.owner.equals("bench105/Probe")){
                    m.instructions.insertBefore(x,new VarInsnNode(ALOAD,0));
                    if(owner){
                       m.instructions.insertBefore(x,new VarInsnNode(ILOAD,20));
                       m.instructions.insertBefore(x,new VarInsnNode(LLOAD,21));
                       m.instructions.insertBefore(x,new VarInsnNode(LLOAD,23));
                    }
                    c.owner="bench105/Fleet";
                    c.name=owner?"ownership":"mode";
                    c.desc="(ZLjava/lang/String;Lbench105/Probe;"+(owner?"IJJ":"")+")V";
                    checks++;
                    next=owner=false;
                }
             }
             m.maxStack+=6;
          }
          for(var x:m.instructions.toArray()){
            if(x.getOpcode()!=ICONST_2)continue;
            boolean change=id.equals("ShipProbe");
            if(!change){
              var u=x.getPrevious();
              for(int j=0;u!=null&&j<6;j++,u=u.getPrevious())
                if(u instanceof MethodInsnNode c&&c.owner.endsWith("/ShipIslands")&&c.name.equals("activeShips"))change=true;
            }
            if(change){edits++;m.instructions.set(x,new IntInsnNode(BIPUSH,34));}
          }
        }
        if(id.equals("Probe") && checks!=2)throw new AssertionError("motion checks "+checks);
        if(edits!=(id.equals("Probe")?3:1))throw new AssertionError("roster sites "+id+" "+edits);
        var out=new ClassWriter(0);node.accept(out);Files.write(dir.resolve(n),out.toByteArray());
      }
    }
 }
}