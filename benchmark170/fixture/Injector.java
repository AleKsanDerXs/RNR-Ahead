import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import java.nio.file.*;
public class Injector {
 public static void main(String[] args)throws Exception{
  var file=Path.of(args[0]);
  var c=new ClassNode();
  new ClassReader(Files.readAllBytes(file)).accept(c,0);
  int changed=0;
  for(var m:c.methods)if(m.name.equals("setup") && m.desc.equals("(Lnet/minecraft/server/level/ServerLevel;)V")){
   var ins=new InsnList();
   ins.add(new VarInsnNode(Opcodes.ALOAD,1));
   ins.add(new MethodInsnNode(Opcodes.INVOKESTATIC,"bench105/History","seed",m.desc,false));
   m.instructions.insert(ins);
   changed++;
  }
  if(changed!=1)throw new AssertionError();
  var out=new ClassWriter(0);
  c.accept(out); Files.write(file,out.toByteArray());
 }
}