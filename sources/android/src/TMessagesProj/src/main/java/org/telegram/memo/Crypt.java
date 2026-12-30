package org.telegram.memo;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Arrays;
import javax.crypto.*;
import javax.crypto.spec.*;

/** AES-256-GCM in constant memory: the platform cipher keeps the whole ciphertext in RAM until the tag is checked. */
final class Crypt {
    static final class WrongPassword extends IOException {}

    static final byte[] MAGIC="NGRAM01".getBytes(StandardCharsets.US_ASCII);
    private static final int SALT=16,NONCE=12,TAG=16,ROUNDS=600000,BLOCK=65536;

    private final Cipher stream;
    private final byte[] mask;
    private final long[] high=new long[256],low=new long[256],rest=new long[256];
    private long y0,y1,length;

    private Crypt(byte[] key,byte[] nonce) throws GeneralSecurityException {
        var secret=new SecretKeySpec(key,"AES");
        var ecb=Cipher.getInstance("AES/ECB/NoPadding");
        ecb.init(Cipher.ENCRYPT_MODE,secret);
        var h=ByteBuffer.wrap(ecb.doFinal(new byte[16]));
        high[128]=h.getLong();
        low[128]=h.getLong();
        for (int i=64;i>0;i>>=1) {
            high[i]=high[i*2]>>>1^((low[i*2]&1)==0?0:0xe1L<<56);
            low[i]=low[i*2]>>>1|high[i*2]<<63;
        }
        for (int i=2;i<256;i*=2) for (int j=1;j<i;j++) {
            high[i+j]=high[i]^high[j];
            low[i+j]=low[i]^low[j];
        }
        for (int i=1;i<256;i++) {
            long value=i;
            for (int bit=0;bit<8;bit++) value=(value&1)==0?value>>>1:value>>>1^0xe1L<<56;
            rest[i]=value;
        }
        var counter=ByteBuffer.allocate(16).put(nonce).putInt(1).array();
        mask=ecb.doFinal(counter);
        counter[15]=2;
        stream=Cipher.getInstance("AES/CTR/NoPadding");
        stream.init(Cipher.ENCRYPT_MODE,secret,new IvParameterSpec(counter));
    }

    private void block(long a,long b) {
        a^=y0;
        b^=y1;
        long hi=0,lo=0;
        for (int i=0;i<16;i++) {
            int at=(int)(i<8?b>>>8*i:a>>>8*(i-8))&255;
            int out=(int)lo&255;
            lo=lo>>>8|hi<<56;
            hi=hi>>>8^rest[out];
            hi^=high[at];
            lo^=low[at];
        }
        y0=hi;
        y1=lo;
    }

    private void hash(byte[] data,int size) {
        length+=size;
        var view=ByteBuffer.wrap(data,0,size);
        while (view.remaining()>=16) block(view.getLong(),view.getLong());
        if (view.hasRemaining()) {
            byte[] last=new byte[16];
            view.get(last,0,view.remaining());
            var tail=ByteBuffer.wrap(last);
            block(tail.getLong(),tail.getLong());
        }
    }

    private byte[] tag() {
        block(0,length*8);
        byte[] tag=ByteBuffer.allocate(16).putLong(y0).putLong(y1).array();
        for (int i=0;i<16;i++) tag[i]^=mask[i];
        return tag;
    }

    private static byte[] derive(String password,byte[] salt) throws GeneralSecurityException {
        var mac=Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(password.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
        mac.update(salt);
        byte[] step=mac.doFinal(new byte[]{0,0,0,1}),key=step.clone();
        for (int round=1;round<ROUNDS;round++) {
            step=mac.doFinal(step);
            for (int i=0;i<key.length;i++) key[i]^=step[i];
        }
        return key;
    }

    static int fill(InputStream in,byte[] data,int from) throws IOException {
        int at=from;
        for (int n;at<data.length && (n=in.read(data,at,data.length-at))>0;) at+=n;
        return at;
    }

    static boolean sealed(byte[] head) {
        return head.length>=MAGIC.length && Arrays.equals(Arrays.copyOf(head,MAGIC.length),MAGIC);
    }

    static void seal(InputStream in,OutputStream out,String password,Runnable check) throws IOException,GeneralSecurityException {
        byte[] buffer=new byte[BLOCK];
        if (password.isEmpty()) {
            for (int n;(n=in.read(buffer))>0;) {check.run();out.write(buffer,0,n);}
            return;
        }
        byte[] salt=new byte[SALT],nonce=new byte[NONCE];
        var random=new SecureRandom();
        random.nextBytes(salt);
        random.nextBytes(nonce);
        var crypt=new Crypt(derive(password,salt),nonce);
        out.write(MAGIC);
        out.write(salt);
        out.write(nonce);
        for (int n;(n=fill(in,buffer,0))>0;) {
            check.run();
            byte[] data=crypt.stream.update(buffer,0,n);
            crypt.hash(data,n);
            out.write(data);
        }
        out.write(crypt.tag());
    }

    /** The output is only trustworthy once this returns. */
    static void open(InputStream in,OutputStream out,String password,Runnable check) throws IOException,GeneralSecurityException {
        byte[] head=new byte[MAGIC.length];
        int first=fill(in,head,0);
        if (!sealed(head)) {
            out.write(head,0,first);
            seal(in,out,"",check);
            return;
        }
        byte[] salt=new byte[SALT],nonce=new byte[NONCE],buffer=new byte[BLOCK+TAG];
        if (fill(in,salt,0)!=SALT || fill(in,nonce,0)!=NONCE || fill(in,buffer,BLOCK)!=buffer.length) throw new EOFException();
        var crypt=new Crypt(derive(password,salt),nonce);
        while (true) {
            check.run();
            System.arraycopy(buffer,BLOCK,buffer,0,TAG);
            int n=fill(in,buffer,TAG)-TAG;
            if (n>0) {
                crypt.hash(buffer,n);
                out.write(crypt.stream.update(buffer,0,n));
            }
            if (n<BLOCK) {
                if (!MessageDigest.isEqual(crypt.tag(),Arrays.copyOfRange(buffer,n,n+TAG))) throw new WrongPassword();
                return;
            }
        }
    }
}
