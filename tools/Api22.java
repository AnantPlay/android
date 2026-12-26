import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.SimpleRemapper;

import java.io.FileOutputStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Makes a Media3 jar run on Android 5.1 (it is built for 6.0). Run once per Media3 version, on the untouched jars; the result is what is in libs/:
 *   javac -cp asm-9.7.1.jar:asm-commons-9.7.1.jar -d /tmp/api22 tools/Api22.java
 *   java -cp /tmp/api22:asm-9.7.1.jar:asm-commons-9.7.1.jar Api22 media3-exoplayer-1.11.1.jar libs/media3-exoplayer-1.11.1.jar     (and media3-common)
 * On Android 6 and later the patched code does what it did: Old and Old$Track pass the call on. It stops when a method it patches is gone.
 */
public class Api22 {
    static final String OLD = "me/champdev/weblock/Old";
    /** class.method -> what it answers below Android 6, before its own code runs: a number, "V" for nothing, "@x" for Old.x(its arguments). */
    static final Map<String, String> EARLY = new HashMap<>();
    /** Calls handed to a static method of Old with the same name, the object first. */
    static final Set<String> MOVED = new HashSet<>();
    static {
        String x = "androidx/media3/exoplayer/", c = "androidx/media3/common/util/Util.";
        EARLY.put(x + "mediacodec/MediaCodecInfo.getMaxSupportedInstances", "-1");
        EARLY.put(x + "mediacodec/MediaCodecDecoderException.getErrorCode", "0");
        EARLY.put(x + "mediacodec/SynchronousMediaCodecAdapter.setOnFrameRenderedListener", "V");
        EARLY.put(x + "video/MediaCodecVideoRenderer.codecNeedsSetOutputSurfaceWorkaround", "1");   // no setOutputSurface: a new decoder for a new surface
        EARLY.put(x + "DefaultSuitableOutputChecker.enable", "V");
        EARLY.put(x + "DefaultSuitableOutputChecker.disable", "V");
        EARLY.put(x + "DefaultSuitableOutputChecker.isSelectedOutputSuitableForPlayback", "1");
        EARLY.put(c + "isTrafficRestricted", "0");
        EARLY.put(c + "getDisplaySize", "@displaySize");
        MOVED.add("android/content/Context.checkSelfPermission");
        MOVED.add("android/media/AudioManager.isStreamMute");
        MOVED.add("android/media/AudioTrack.getBufferSizeInFrames");
    }

    public static void main(String[] a) throws Exception {
        Set<String> done = new HashSet<>();
        try (ZipFile in = new ZipFile(a[0]); ZipOutputStream out = new ZipOutputStream(new FileOutputStream(a[1]))) {
            for (ZipEntry e : Collections.list(in.entries())) {
                byte[] b = in.getInputStream(e).readAllBytes();
                ZipEntry to = new ZipEntry(e.getName());
                to.setTime(0);
                out.putNextEntry(to);
                out.write(e.getName().endsWith(".class") ? patch(b, done) : b);
            }
            for (String k : EARLY.keySet()) if (in.getEntry(k.substring(0, k.lastIndexOf('.')) + ".class") != null && !done.contains(k)) throw new IllegalStateException("not found: " + k);
        }
        System.out.println(a[1] + ": " + done);
    }

    static byte[] patch(byte[] b, Set<String> done) {
        ClassReader r = new ClassReader(b);
        ClassWriter w = new ClassWriter(0);
        boolean[] hit = {false};
        ClassVisitor remap = new ClassRemapper(w, new SimpleRemapper("android/media/AudioTrack$Builder", OLD + "$Track") {
            @Override public String map(String name) { String to = super.map(name); if (to != null) { hit[0] = true; done.add("AudioTrack.Builder"); } return to; }
        });
        r.accept(new ClassVisitor(Opcodes.ASM9, remap) {
            @Override public void visitInnerClass(String name, String outer, String inner, int acc) {
                if (!name.equals("android/media/AudioTrack$Builder")) super.visitInnerClass(name, outer, inner, acc);
            }

            @Override public MethodVisitor visitMethod(int acc, String name, String desc, String sig, String[] ex) {
                String early = EARLY.get(r.getClassName() + "." + name);
                return new MethodVisitor(Opcodes.ASM9, super.visitMethod(acc, name, desc, sig, ex)) {
                    @Override public void visitCode() {
                        super.visitCode();
                        if (early == null) return;
                        hit[0] = true;
                        done.add(r.getClassName() + "." + name);
                        Label rest = new Label();
                        visitFieldInsn(Opcodes.GETSTATIC, "android/os/Build$VERSION", "SDK_INT", "I");
                        visitIntInsn(Opcodes.BIPUSH, 23);
                        visitJumpInsn(Opcodes.IF_ICMPGE, rest);
                        if (early.equals("V")) visitInsn(Opcodes.RETURN);
                        else if (early.startsWith("@")) {
                            for (int i = 0; i < Type.getArgumentTypes(desc).length; i++) visitVarInsn(Opcodes.ALOAD, i);   // a static method, objects only
                            visitMethodInsn(Opcodes.INVOKESTATIC, OLD, early.substring(1), desc, false);
                            visitInsn(Type.getReturnType(desc).getOpcode(Opcodes.IRETURN));
                        } else {
                            visitInsn(Opcodes.ICONST_0 + Integer.parseInt(early));
                            visitInsn(Opcodes.IRETURN);
                        }
                        visitLabel(rest);
                        visitFrame(Opcodes.F_SAME, 0, null, 0, null);
                    }

                    @Override public void visitMethodInsn(int op, String owner, String m, String d, boolean itf) {
                        if (op == Opcodes.INVOKEVIRTUAL && MOVED.contains(owner + "." + m)) {
                            hit[0] = true;
                            done.add(owner + "." + m);
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, OLD, m, "(L" + owner + ";" + d.substring(1), false);
                        } else super.visitMethodInsn(op, owner, m, d, itf);
                    }

                    @Override public void visitMaxs(int stack, int locals) { super.visitMaxs(Math.max(stack, early == null ? 0 : 2), locals); }
                };
            }
        }, 0);
        return hit[0] ? w.toByteArray() : b;   // a class with nothing to patch goes through byte for byte
    }
}
