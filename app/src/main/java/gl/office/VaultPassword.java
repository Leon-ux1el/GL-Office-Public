package gl.office;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

final class VaultPassword {
    private static final int MAGIC=0x474c4b31;
    private static final int ITERATIONS=600_000;
    private static final int SALT=16, NONCE=12, KEY=32, TAG=16;
    static final int RECORD_SIZE=4+SALT+NONCE+KEY+TAG;
    private static final String TRANSFORM="AES/GCM/NoPadding";
    private static final SecureRandom RANDOM=new SecureRandom();

    static byte[] create(char[] password) throws Exception {
        byte[] key=new byte[KEY];
        RANDOM.nextBytes(key);
        try { return wrap(password,key); }
        finally { Arrays.fill(key,(byte)0); }
    }

    static byte[] change(char[] current,char[] next,byte[] record) throws Exception {
        byte[] key=unwrap(current,record);
        try {
            byte[] updated=wrap(next,key);
            byte[] check=unwrap(next,updated);
            try {
                if(!MessageDigest.isEqual(key,check)) throw new IOException("Проверка нового пароля не прошла");
            } finally { Arrays.fill(check,(byte)0); }
            return updated;
        } finally { Arrays.fill(key,(byte)0); }
    }

    private static byte[] wrap(char[] password,byte[] key) throws Exception {
        byte[] salt=new byte[SALT];
        RANDOM.nextBytes(salt);
        Cipher cipher=Cipher.getInstance(TRANSFORM);
        cipher.init(Cipher.ENCRYPT_MODE,derive(password,salt));
        cipher.updateAAD(header(salt));
        byte[] nonce=cipher.getIV();
        if(nonce.length!=NONCE) throw new IOException("Не удалось защитить ключ хранилища");
        return ByteBuffer.allocate(RECORD_SIZE).put(header(salt)).put(nonce).put(cipher.doFinal(key)).array();
    }

    static SecretKey unlock(char[] password,byte[] record) throws Exception {
        byte[] key=unwrap(password,record);
        try { return new SecretKeySpec(key,"AES"); }
        finally { Arrays.fill(key,(byte)0); }
    }

    private static byte[] unwrap(char[] password,byte[] record) throws Exception {
        if(record.length!=RECORD_SIZE) throw new IOException("Файл ключа хранилища повреждён");
        ByteBuffer input=ByteBuffer.wrap(record);
        if(input.getInt()!=MAGIC) throw new IOException("Неизвестный формат ключа хранилища");
        byte[] salt=new byte[SALT], nonce=new byte[NONCE], wrapped=new byte[KEY+TAG];
        input.get(salt).get(nonce).get(wrapped);
        Cipher cipher=Cipher.getInstance(TRANSFORM);
        cipher.init(Cipher.DECRYPT_MODE,derive(password,salt),new GCMParameterSpec(TAG*8,nonce));
        cipher.updateAAD(header(salt));
        return cipher.doFinal(wrapped);
    }

    private static byte[] header(byte[] salt) {
        return ByteBuffer.allocate(4+SALT).putInt(MAGIC).put(salt).array();
    }

    private static SecretKey derive(char[] password,byte[] salt) throws Exception {
        byte[] bytes;
        try {
            SecretKeyFactory factory=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            PBEKeySpec spec=new PBEKeySpec(password,salt,ITERATIONS,KEY*8);
            try { bytes=factory.generateSecret(spec).getEncoded(); }
            finally { spec.clearPassword(); }
        } catch(NoSuchAlgorithmException e) {
            bytes=deriveCompatibility(password,salt,ITERATIONS);
        }
        try { return new SecretKeySpec(bytes,"AES"); }
        finally { Arrays.fill(bytes,(byte)0); }
    }

    // Android 7 provides HMAC-SHA256 but may lack the named PBKDF2 factory.
    static byte[] deriveCompatibility(char[] password,byte[] salt,int iterations) throws Exception {
        ByteBuffer encoded=StandardCharsets.UTF_8.encode(CharBuffer.wrap(password));
        byte[] raw=new byte[encoded.remaining()];
        encoded.get(raw);
        if(encoded.hasArray()) Arrays.fill(encoded.array(),(byte)0);
        byte[] block=new byte[KEY];
        try {
            Mac mac=Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(raw,"HmacSHA256"));
            mac.update(salt);
            mac.update(new byte[]{0,0,0,1});
            mac.doFinal(block,0);
            byte[] result=block.clone();
            for(int i=1;i<iterations;i++) {
                mac.update(block);
                mac.doFinal(block,0);
                for(int n=0;n<KEY;n++) result[n]^=block[n];
            }
            return result;
        } finally { Arrays.fill(raw,(byte)0); Arrays.fill(block,(byte)0); }
    }
}
