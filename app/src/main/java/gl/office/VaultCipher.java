package gl.office;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Arrays;
import javax.crypto.*;
import javax.crypto.spec.*;

final class VaultCipher {
    private static final int MAGIC=0x474c5631;
    private static final int BLOCK=256*1024, TAG=16, KEY=32, IV=12, META_LIMIT=8192;
    private static final String AES="AES/GCM/NoPadding";
    private static final byte[] DOMAIN="GL Office vault v1".getBytes(StandardCharsets.US_ASCII);
    private static final SecureRandom RANDOM=new SecureRandom();
    static final class Metadata {
        final String name,mime,folder;
        Metadata(String name,String mime) { this(name,mime,""); }
        Metadata(String name,String mime,String folder) { this.name=name; this.mime=mime; this.folder=folder; }
    }

    static byte[] seal(SecretKey master,String id,Metadata metadata,InputStream input,OutputStream target) throws Exception {
        DataOutputStream out=new DataOutputStream(target);
        byte[] raw=new byte[KEY];
        RANDOM.nextBytes(raw);
        byte[] buffer=new byte[BLOCK];
        try {
            Cipher wrap=Cipher.getInstance(AES);
            wrap.init(Cipher.ENCRYPT_MODE,master);
            wrap.updateAAD(identity(id));
            byte[] nonce=wrap.getIV();
            if(nonce.length!=IV) throw new GeneralSecurityException("Хранилище не поддерживает этот способ шифрования");
            out.writeInt(MAGIC); out.write(nonce); out.write(wrap.doFinal(raw));
            SecretKey fileKey=new SecretKeySpec(raw,"AES");
            ByteArrayOutputStream data=new ByteArrayOutputStream();
            try(DataOutputStream header=new DataOutputStream(data)) {
                header.writeUTF(metadata.name); header.writeUTF(metadata.mime);
                if(!metadata.folder.isEmpty()) header.writeUTF(metadata.folder);
            }
            byte[] meta=data.toByteArray();
            if(meta.length>META_LIMIT) throw new IOException("Слишком длинное имя файла");
            writeBlock(out,fileKey,id,0,meta,meta.length);
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            long index=1;
            for(int n;(n=readBlock(input,buffer))>0;) {
                writeBlock(out,fileKey,id,index++,buffer,n);
                digest.update(buffer,0,n);
            }
            writeBlock(out,fileKey,id,index,buffer,0);
            out.flush();
            return digest.digest();
        } finally { Arrays.fill(raw,(byte)0); Arrays.fill(buffer,(byte)0); }
    }
    private static int readBlock(InputStream in,byte[] buffer) throws IOException {
        int size=0;
        while(size<buffer.length) {
            int n=in.read(buffer,size,buffer.length-size);
            if(n<0) break;
            if(n==0) {
                int value=in.read();
                if(value<0) break;
                buffer[size++]=(byte)value;
            } else size+=n;
        }
        return size;
    }
    static byte[] digest(InputStream in) throws Exception {
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        byte[] data=new byte[BLOCK];
        try {
            for(int n;(n=readBlock(in,data))>0;) digest.update(data,0,n);
            return digest.digest();
        } finally { Arrays.fill(data,(byte)0); }
    }
    private static byte[] identity(String id) {
        byte[] name=id.getBytes(StandardCharsets.US_ASCII);
        return ByteBuffer.allocate(DOMAIN.length+name.length).put(DOMAIN).put(name).array();
    }
    // A fresh random key is generated per file. Each record index is used once as its nonce.
    private static Cipher record(int mode,SecretKey key,String id,long index,int length) throws Exception {
        Cipher cipher=Cipher.getInstance(AES);
        byte[] nonce=ByteBuffer.allocate(IV).putInt(0).putLong(index).array();
        cipher.init(mode,key,new GCMParameterSpec(TAG*8,nonce));
        cipher.updateAAD(identity(id));
        cipher.updateAAD(ByteBuffer.allocate(12).putLong(index).putInt(length).array());
        return cipher;
    }
    private static void writeBlock(DataOutputStream out,SecretKey key,String id,long index,byte[] data,int length) throws Exception {
        out.writeInt(length);
        out.write(record(Cipher.ENCRYPT_MODE,key,id,index,length).doFinal(data,0,length));
    }
    private static byte[] readBlock(DataInputStream in,SecretKey key,String id,long index,int max) throws Exception {
        int length=in.readInt();
        if(length<0 || length>max) throw new IOException("Повреждён блок зашифрованного файла");
        byte[] data=new byte[length+TAG];
        in.readFully(data);
        return record(Cipher.DECRYPT_MODE,key,id,index,length).doFinal(data);
    }
    static final class Open implements Closeable {
        final DataInputStream in;
        final SecretKey key;
        final String id;
        final Metadata metadata;
        Open(SecretKey master,String id,InputStream source) throws Exception {
            in=new DataInputStream(source);
            this.id=id;
            if(in.readInt()!=MAGIC) throw new IOException("Неизвестная версия хранилища");
            byte[] nonce=new byte[IV], wrapped=new byte[KEY+TAG];
            in.readFully(nonce); in.readFully(wrapped);
            Cipher unwrap=Cipher.getInstance(AES);
            unwrap.init(Cipher.DECRYPT_MODE,master,new GCMParameterSpec(TAG*8,nonce));
            unwrap.updateAAD(identity(id));
            byte[] raw=unwrap.doFinal(wrapped);
            try { key=new SecretKeySpec(raw,"AES"); }
            finally { Arrays.fill(raw,(byte)0); }
            byte[] meta=readBlock(in,key,id,0,META_LIMIT);
            try(DataInputStream fields=new DataInputStream(new ByteArrayInputStream(meta))) {
                String name=fields.readUTF(), mime=fields.readUTF();
                metadata=new Metadata(name,mime,fields.available()==0?"":fields.readUTF());
                if(fields.read()!=-1) throw new IOException("Повреждён заголовок хранилища");
            } finally { Arrays.fill(meta,(byte)0); }
        }
        byte[] readPayload(OutputStream output) throws Exception {
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            for(long index=1;;index++) {
                byte[] plain=readBlock(in,key,id,index,BLOCK);
                if(plain.length==0) {
                    if(in.read()!=-1) throw new IOException("Лишние данные в хранилище");
                    return digest.digest();
                }
                try {
                    digest.update(plain);
                    if(output!=null) output.write(plain);
                } finally { Arrays.fill(plain,(byte)0); }
            }
        }
        @Override public void close() throws IOException { in.close(); }
    }
}
