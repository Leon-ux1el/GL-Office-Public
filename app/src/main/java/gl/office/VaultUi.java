package gl.office;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.security.keystore.*;
import android.system.Os;
import android.system.OsConstants;
import android.text.InputFilter;
import android.text.InputType;
import android.util.AtomicFile;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.view.WindowManager;
import java.io.*;
import java.security.*;
import java.util.*;
import java.util.function.Consumer;
import javax.crypto.*;

final class VaultUi {
    private static final int PICK=30, DESTINATION=31, AUTH=32;
    private static final Object KEY_LOCK=new Object();
    private static final String ALIAS="gl.office.vault.wrap.v1";
    private final OfficeActivity a;
    private final File directory, legacyDirectory;
    private final AtomicFile passwordFile;
    private final VaultBrowser browser;
    private Runnable afterLegacyAuth;
    private File restoring;
    private SecretKey restoreKey;
    private static final class Entry {
        final File file;
        final String id;
        final VaultCipher.Metadata data;
        Entry(File file,VaultCipher.Metadata data) {
            this.file=file; this.data=data;
            id=file.getName().substring(0,file.getName().length()-4);
        }
    }
    private static final String RESTORE_FILE="gl.vault.restore.file", RESTORE_LEGACY="gl.vault.restore.legacy";
    VaultUi(OfficeActivity activity,Bundle state) {
        a=activity;
        directory=new File(a.getNoBackupFilesDir(),"vault-v2");
        legacyDirectory=new File(a.getNoBackupFilesDir(),"vault-v1");
        passwordFile=new AtomicFile(new File(directory,"key.glk"));
        browser=new VaultBrowser(a,this);
        if(state!=null) {
            String name=state.getString(RESTORE_FILE);
            if(validEntryName(name)) restoring=new File(state.getBoolean(RESTORE_LEGACY)?legacyDirectory:directory,name);
        }
    }
    void saveState(Bundle state) {
        if(restoring==null) return;
        state.putString(RESTORE_FILE,restoring.getName());
        state.putBoolean(RESTORE_LEGACY,legacyDirectory.equals(restoring.getParentFile()));
    }
    private boolean validEntryName(String name) {
        return name!=null && name.matches("[0-9a-f-]{36}\\.glv");
    }
    void show() {
        List<String> labels=new ArrayList<>(Arrays.asList("Скрыть файл","Открыть хранилище","Подключённые папки"));
        List<Runnable> actions=new ArrayList<>(Arrays.asList(() -> browser.selectFile(this::pick,this::inspectSource),this::openCurrent,browser::manage));
        if(passwordFile.getBaseFile().isFile()) {
            labels.add("Сменить пароль");
            actions.add(this::changePassword);
        }
        if(files(legacyDirectory).length>0) {
            labels.add("Файлы из версии 0.1.2");
            actions.add(this::openLegacy);
        }
        a.menu("Хранилище файлов",labels.toArray(new String[0]),actions.toArray(new Runnable[0]));
    }
    private void openCurrent() {
        if(files(directory).length==0) { a.status("Хранилище пусто"); return; }
        password(false,key -> list(directory,key));
    }
    private void openLegacy() {
        authenticateLegacy(() -> job(() -> listContents(legacyDirectory,legacyMaster())));
    }
    private void pick() {
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        start(intent,PICK);
    }
    private void start(Intent intent,int code) {
        try { a.startActivityForResult(intent,code); } catch(ActivityNotFoundException e) {
            if(code==DESTINATION) { restoring=null; restoreKey=null; }
            if(code==AUTH) afterLegacyAuth=null;
            a.error(e);
        }
    }
    boolean result(int request,int result,Intent data) {
        if(browser.result(request,result,data)) return true;
        if(request==AUTH) {
            Runnable action=afterLegacyAuth; afterLegacyAuth=null;
            if(result==Activity.RESULT_OK && action!=null) action.run();
            return true;
        }
        if(request==PICK) {
            if(result==Activity.RESULT_OK && data!=null && valid(data.getData())) inspectSource(data.getData());
            return true;
        }
        if(request==DESTINATION) {
            File file=restoring; restoring=null;
            SecretKey key=restoreKey; restoreKey=null;
            if(file!=null && result==Activity.RESULT_OK && data!=null && valid(data.getData())) {
                Uri destination=data.getData();
                if(legacyDirectory.equals(file.getParentFile()))
                    authenticateLegacy(() -> restore(file,destination,key));
                else if(key!=null) restore(file,destination,key);
                else password(false,unlocked -> restore(file,destination,unlocked));
            }
            return true;
        }
        return false;
    }
    private boolean valid(Uri uri) { return uri!=null && "content".equals(uri.getScheme()); }
    @SuppressWarnings("deprecation")
    private void authenticateLegacy(Runnable action) {
        KeyguardManager keyguard=(KeyguardManager)a.getSystemService(Context.KEYGUARD_SERVICE);
        if(keyguard==null || !keyguard.isDeviceSecure()) {
            a.status("Включи PIN, пароль или графический ключ экрана Android");
            return;
        }
        Intent intent=keyguard.createConfirmDeviceCredentialIntent("GL Office · Хранилище","Подтверди блокировку экрана");
        if(intent==null) { a.status("Android не открыл подтверждение блокировки экрана"); return; }
        afterLegacyAuth=action;
        start(intent,AUTH);
    }
    private SecretKey legacyMaster() throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        Key key=store.getKey(ALIAS,null);
        if(key instanceof SecretKey) return (SecretKey)key;
        throw new IOException("Ключ хранилища версии 0.1.2 недоступен");
    }
    private File[] files(File folder) {
        File[] values=folder.listFiles((dir,name) -> validEntryName(name));
        return values==null?new File[0]:values;
    }
    private EditText passwordField(String hint) {
        EditText field=a.field(hint,true);
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(160)});
        field.setSaveEnabled(false);
        if(Build.VERSION.SDK_INT>=26) field.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        return field;
    }
    private void password(boolean allowCreate,Consumer<SecretKey> action) {
        boolean setup=!passwordFile.getBaseFile().isFile() && allowCreate && files(directory).length==0;
        if(!setup && !passwordFile.getBaseFile().isFile()) {
            a.error(new IOException("Файл ключа хранилища недоступен"));
            return;
        }
        LinearLayout form=a.column();
        form.setPadding(a.dp(17),a.dp(8),a.dp(17),0);
        EditText first=passwordField(setup?"Пароль от 10 символов":"Пароль хранилища");
        form.addView(first,new LinearLayout.LayoutParams(-1,-2));
        EditText repeat=setup?passwordField("Повтори пароль"):null;
        if(repeat!=null) {
            LinearLayout.LayoutParams second=new LinearLayout.LayoutParams(-1,-2);
            second.topMargin=a.dp(7);
            form.addView(repeat,second);
        }
        AlertDialog.Builder builder=new OfficeDialogs(a).setTitle(setup?"Создать пароль хранилища":"Открыть хранилище")
            .setView(form).setNegativeButton("Отмена",null).setPositiveButton(setup?"Создать":"Открыть",null);
        if(setup) builder.setMessage("Пароль защищает зашифрованные файлы. Сохранить доступ к ним без пароля нельзя.");
        AlertDialog dialog=builder.create();
        dialog.setOnDismissListener(d -> {
            first.getText().clear();
            if(repeat!=null) repeat.getText().clear();
        });
        secure(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if(first.length()==0 || setup && Character.codePointCount(first.getText(),0,first.length())<10) {
                first.setError(setup?"Введи не менее 10 символов":"Введи пароль");
                return;
            }
            if(repeat!=null && !android.text.TextUtils.equals(first.getText(),repeat.getText())) {
                repeat.setError("Пароли различаются");
                return;
            }
            char[] value=passwordChars(first);
            dialog.dismiss();
            job(() -> {
                SecretKey key;
                try { key=openPassword(value,setup); }
                catch(AEADBadTagException e) { throw new IOException("Пароль неверный или файл ключа повреждён"); }
                finally { Arrays.fill(value,'\0'); }
                done(() -> action.accept(key));
            });
        });
    }
    private void changePassword() {
        LinearLayout form=a.column();
        form.setPadding(a.dp(17),a.dp(8),a.dp(17),0);
        EditText current=passwordField("Текущий пароль");
        EditText next=passwordField("Новый пароль от 10 символов");
        EditText repeat=passwordField("Повтори новый пароль");
        form.addView(current,new LinearLayout.LayoutParams(-1,-2));
        for(EditText field:new EditText[]{next,repeat}) {
            LinearLayout.LayoutParams row=new LinearLayout.LayoutParams(-1,-2);
            row.topMargin=a.dp(7);
            form.addView(field,row);
        }
        AlertDialog dialog=new OfficeDialogs(a).setTitle("Сменить пароль хранилища")
            .setView(form).setNegativeButton("Отмена",null).setPositiveButton("Сменить",null).create();
        dialog.setOnDismissListener(d -> {
            current.getText().clear();
            next.getText().clear();
            repeat.getText().clear();
        });
        secure(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if(current.length()==0) {
                current.setError("Введи текущий пароль");
                return;
            }
            if(Character.codePointCount(next.getText(),0,next.length())<10) {
                next.setError("Введи не менее 10 символов");
                return;
            }
            if(!android.text.TextUtils.equals(next.getText(),repeat.getText())) {
                repeat.setError("Пароли различаются");
                return;
            }
            if(android.text.TextUtils.equals(current.getText(),next.getText())) {
                next.setError("Новый пароль должен отличаться");
                return;
            }
            char[] oldValue=passwordChars(current), newValue=passwordChars(next);
            dialog.dismiss();
            job(() -> {
                try {
                    synchronized(KEY_LOCK) {
                        byte[] updated=VaultPassword.change(oldValue,newValue,readKeyRecord());
                        writeKeyRecord(updated);
                    }
                } catch(AEADBadTagException e) {
                    throw new IOException("Текущий пароль неверный или файл ключа повреждён");
                } finally {
                    Arrays.fill(oldValue,'\0');
                    Arrays.fill(newValue,'\0');
                }
                done(() -> a.status("Пароль хранилища изменён"));
            });
        });
    }

    private char[] passwordChars(EditText field) {
        char[] value=new char[field.length()];
        field.getText().getChars(0,field.length(),value,0);
        return value;
    }
    private byte[] readKeyRecord() throws IOException {
        try(InputStream input=passwordFile.openRead()) {
            return Formats.read(input,VaultPassword.RECORD_SIZE);
        }
    }
    private void writeKeyRecord(byte[] record) throws Exception {
        File staging=File.createTempFile("key-",".tmp",directory);
        try {
            try(FileOutputStream output=new FileOutputStream(staging)) {
                output.write(record);
                output.getFD().sync();
            }
            try(InputStream input=new FileInputStream(staging)) {
                if(!MessageDigest.isEqual(record,Formats.read(input,VaultPassword.RECORD_SIZE)))
                    throw new IOException("Не удалось проверить запись ключа");
            }
            Os.rename(staging.getAbsolutePath(),passwordFile.getBaseFile().getAbsolutePath());
            try {
                syncDirectory(directory);
                syncDirectory(directory.getParentFile());
            } catch(Exception e) {
                throw new IOException("Android не подтвердил сохранение ключа. Проверь вход с новым паролем.",e);
            }
        } finally { staging.delete(); }
    }
    private SecretKey openPassword(char[] value,boolean setup) throws Exception {
        synchronized(KEY_LOCK) {
            if(!passwordFile.getBaseFile().isFile()) {
                if(!setup || files(directory).length!=0) throw new IOException("Файл ключа хранилища недоступен");
                if(!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory())
                    throw new IOException("Не удалось создать хранилище");
                writeKeyRecord(VaultPassword.create(value));
            }
            return VaultPassword.unlock(value,readKeyRecord());
        }
    }
    private String cleanName(String value) {
        if(value==null || value.trim().isEmpty()) return "Файл";
        String clean=value.replace('/','_').replace('\\','_').replaceAll("[\\p{Cntrl}\\p{Cf}]","").trim();
        if(clean.equals(".") || clean.equals("..") || clean.isEmpty()) clean="Файл";
        return clean.length()>220?clean.substring(0,220):clean;
    }
    private String documentId(Uri uri) {
        if(!VaultLocation.LOCAL_AUTHORITY.equals(uri.getAuthority()) || !DocumentsContract.isDocumentUri(a,uri)) return "";
        try { return DocumentsContract.getDocumentId(uri); }
        catch(IllegalArgumentException e) { return ""; }
    }
    private VaultCipher.Metadata sourceInfo(Uri source) {
        String name=null;
        try(Cursor cursor=a.getContentResolver().query(source,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
            if(cursor!=null && cursor.moveToFirst()) name=cursor.getString(0);
        }
        String mime=a.getContentResolver().getType(source);
        if(mime==null || !mime.matches("[a-zA-Z0-9.+_-]+/[a-zA-Z0-9.+_-]+") || mime.length()>120)
            mime="application/octet-stream";
        return new VaultCipher.Metadata(cleanName(name),mime,VaultLocation.parent(documentId(source)));
    }
    private void inspectSource(Uri uri) {
        job(() -> {
            VaultCipher.Metadata info=sourceInfo(uri);
            done(() -> secure(new OfficeDialogs(a).setTitle("Скрыть «"+info.name+"»?")
                .setMessage("GL Office зашифрует файл и проверит копию. Если проводник разрешит, исходник будет удалён.\n\nВосстанови файлы перед удалением приложения или очисткой его данных.")
                .setNegativeButton("Отмена",null).setPositiveButton("Скрыть и зашифровать",(d,w) -> password(true,key -> hide(uri,info,key))).create()));
        });
    }
    private void hide(Uri source,VaultCipher.Metadata info,SecretKey key) {
        a.status("Шифрую и проверяю файл…");
        job(() -> {
            if(!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Не удалось создать хранилище");
            String id=UUID.randomUUID().toString();
            File staging=File.createTempFile("pending-",".tmp",directory);
            File committed=new File(directory,id+".glv");
            boolean moved=false, removed=false;
            String message;
            try {
                byte[] original;
                try(InputStream input=open(source); FileOutputStream output=new FileOutputStream(staging)) {
                    original=VaultCipher.seal(key,id,info,input,output);
                    output.getFD().sync();
                }
                try(InputStream input=new FileInputStream(staging); VaultCipher.Open sealed=new VaultCipher.Open(key,id,input)) {
                    if(!MessageDigest.isEqual(original,sealed.readPayload(null))) throw new IOException("Проверка копии не пройдена");
                }
                if(!staging.renameTo(committed)) throw new IOException("Не удалось записать зашифрованный файл");
                moved=true;
                try {
                    syncDirectory(directory);
                    syncDirectory(directory.getParentFile());
                    if(canDelete(source)) {
                        boolean unchanged;
                        try(InputStream input=open(source)) {
                            unchanged=MessageDigest.isEqual(original,VaultCipher.digest(input));
                        }
                        if(unchanged) removed=DocumentsContract.deleteDocument(a.getContentResolver(),source);
                    }
                    message=removed?"Файл скрыт и зашифрован":"Копия зашифрована. Исходник остался на месте";
                } catch(Exception e) {
                    message="Копия зашифрована. Удаление исходника не подтверждено";
                }
            } finally { if(!moved) staging.delete(); }
            final String notice=message;
            done(() -> a.status(notice));
        });
    }
    private void syncDirectory(File folder) throws Exception {
        FileDescriptor descriptor=Os.open(folder.getAbsolutePath(),OsConstants.O_RDONLY,0);
        try { Os.fsync(descriptor); } finally { Os.close(descriptor); }
    }
    private boolean canDelete(Uri source) {
        if(!DocumentsContract.isDocumentUri(a,source)) return false;
        try(Cursor c=a.getContentResolver().query(source,new String[]{DocumentsContract.Document.COLUMN_FLAGS},null,null,null)) {
            return c!=null && c.moveToFirst() && (c.getLong(0)&DocumentsContract.Document.FLAG_SUPPORTS_DELETE)!=0;
        }
    }
    private InputStream open(Uri uri) throws IOException {
        InputStream input=a.getContentResolver().openInputStream(uri);
        if(input==null) throw new IOException("Файл недоступен");
        return input;
    }
    private void list(File folder,SecretKey key) { job(() -> listContents(folder,key)); }
    private void listContents(File folder,SecretKey key) throws Exception {
        File[] items=files(folder);
        if(items.length==0) { done(() -> a.status("Хранилище пусто")); return; }
        Arrays.sort(items,Comparator.comparingLong(File::lastModified).reversed());
        List<Entry> entries=new ArrayList<>();
        int broken=0;
        for(File file:items) {
            String id=file.getName().substring(0,36);
            try(InputStream input=new FileInputStream(file); VaultCipher.Open reader=new VaultCipher.Open(key,id,input)) {
                entries.add(new Entry(file,reader.metadata));
            } catch(UserNotAuthenticatedException | KeyPermanentlyInvalidatedException e) { throw e; }
            catch(GeneralSecurityException | IOException e) { broken++; }
        }
        int unreadable=broken;
        done(() -> showEntries(entries,unreadable,key));
    }
    private void showEntries(List<Entry> entries,int unreadable,SecretKey key) {
        String title=unreadable==0?"Зашифрованные файлы":"Зашифрованные файлы · недоступно "+unreadable;
        if(entries.isEmpty()) { a.status("Не удалось прочитать содержимое хранилища"); return; }
        String[] names=new String[entries.size()];
        for(int i=0;i<names.length;i++) names[i]=entries.get(i).data.name;
        Runnable[] tasks=new Runnable[entries.size()];
        for(int i=0;i<entries.size();i++) { final Entry entry=entries.get(i); tasks[i]=()->actions(entry,key); }
        a.secureMenu(title,names,tasks);
    }
    private void actions(Entry entry,SecretKey key) {
        a.secureMenu(entry.data.name,new String[]{"Восстановить копию","Удалить из хранилища"},
            ()->chooseDestination(entry,key),()->confirmDelete(entry));
    }
    private void chooseDestination(Entry entry,SecretKey key) {
        job(() -> {
            try(InputStream input=new FileInputStream(entry.file); VaultCipher.Open reader=new VaultCipher.Open(key,entry.id,input)) {
                reader.readPayload(null);
            }
            done(() -> browser.selectFolder(entry.data.folder,() -> pickDestination(entry,key),folder -> {
                Runnable save=() -> restoreToFolder(entry,folder,key);
                if(legacyDirectory.equals(entry.file.getParentFile())) authenticateLegacy(save); else save.run();
            }));
        });
    }
    private void pickDestination(Entry entry,SecretKey key) {
        restoring=entry.file;
        restoreKey=key;
        Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(entry.data.mime).addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_TITLE,entry.data.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if(Build.VERSION.SDK_INT>=26) {
            String folder=VaultLocation.validDocumentId(entry.data.folder)?entry.data.folder:VaultLocation.DOWNLOADS;
            intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                DocumentsContract.buildDocumentUri(VaultLocation.LOCAL_AUTHORITY,folder));
        }
        start(intent,DESTINATION);
    }
    private void restoreToFolder(Entry entry,VaultBrowser.Folder folder,SecretKey key) {
        a.status("Восстанавливаю и проверяю файл…");
        job(() -> {
            Uri destination=browser.create(folder,entry.data.mime,entry.data.name);
            writeRestored(entry.file,destination,key,folder.label());
        });
    }
    private void restore(File file,Uri destination,SecretKey key) {
        a.status("Восстанавливаю и проверяю файл…");
        job(() -> writeRestored(file,destination,key,""));
    }
    private void writeRestored(File file,Uri destination,SecretKey key,String folderLabel) throws Exception {
        byte[] expected;
        VaultCipher.Metadata metadata;
        boolean complete=false;
        try {
            SecretKey master=key!=null?key:legacyMaster();
            String id=file.getName().substring(0,36);
            try(InputStream input=new FileInputStream(file); VaultCipher.Open reader=new VaultCipher.Open(master,id,input);
                OutputStream output=a.getContentResolver().openOutputStream(destination,"wt")) {
                if(output==null) throw new IOException("Не удалось открыть место для записи");
                metadata=reader.metadata;
                expected=reader.readPayload(output);
                output.flush();
            }
            complete=true;
        } finally {
            if(!complete) try {
                if(canDelete(destination)) DocumentsContract.deleteDocument(a.getContentResolver(),destination);
            } catch(Exception ignored) { }
        }
        String problem=null;
        try(InputStream input=open(destination)) {
            if(!MessageDigest.isEqual(expected,VaultCipher.digest(input)))
                problem="Содержимое сохранённого файла отличается";
        } catch(IOException | SecurityException e) {
            problem="Android не дал прочитать результат для проверки";
        }
        String issue=problem;
        String name=restoredName(destination,metadata.name);
        String resolvedFolder=VaultLocation.displayFolder(VaultLocation.parent(documentId(destination)));
        String folder=resolvedFolder.isEmpty()?folderLabel:resolvedFolder;
        done(() -> showRestored(destination,metadata.mime,name,folder,issue));
    }

    private String restoredName(Uri uri,String fallback) {
        try(Cursor cursor=a.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
            if(cursor!=null && cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getString(0);
        } catch(RuntimeException ignored) { }
        return fallback;
    }

    private void showRestored(Uri uri,String mime,String name,String folder,String issue) {
        String place=folder.isEmpty()?"Папка, выбранная в системном окне.":folder;
        String message="Имя: "+name+"\nПапка: "+place+"\n\nЗашифрованная копия сохранена.";
        if(issue!=null) message=issue+".\n\n"+message;
        secure(new OfficeDialogs(a).setTitle(issue==null?"Файл восстановлен и проверен":"Запись не удалось подтвердить")
            .setMessage(message).setNegativeButton("Закрыть",null)
            .setPositiveButton("Открыть файл",(d,w) -> openRestored(uri,mime)).create());
    }
    private void openRestored(Uri uri,String fallbackMime) {
        String mime=fallbackMime;
        try {
            String resolved=a.getContentResolver().getType(uri);
            if(resolved!=null && !"application/octet-stream".equals(resolved)) mime=resolved;
        } catch(RuntimeException ignored) { }
        Intent intent=new Intent(Intent.ACTION_VIEW).setDataAndType(uri,mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setClipData(ClipData.newRawUri("Файл",uri));
        try {
            Intent chooser=Intent.createChooser(intent,"Открыть восстановленный файл");
            a.startActivity(chooser);
        } catch(ActivityNotFoundException | SecurityException e) { a.status("Не удалось открыть файл через Android"); }
    }
    private void confirmDelete(Entry entry) {
        secure(new OfficeDialogs(a).setTitle("Удалить «"+entry.data.name+"»?")
            .setMessage("Эта копия будет удалена из хранилища. Если файл нужен, сначала восстанови его.")
            .setNegativeButton("Отмена",null).setPositiveButton("Удалить",(d,w) -> job(() -> {
                if(!entry.file.delete()) throw new IOException("Не удалось удалить файл");
                done(() -> a.status("Зашифрованная копия удалена"));
            })).create());
    }
    void secure(AlertDialog dialog) {
        if(dialog.getWindow()!=null) dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
    }
    interface Task { void run() throws Exception; }
    void job(Task task) {
        a.setBusy(true);
        a.work(() -> {
            try { task.run(); }
            catch(UserNotAuthenticatedException e) {
                done(() -> a.status("Android не авторизовал старый ключ. Файлы из 0.1.2 сохранены"));
            } catch(KeyPermanentlyInvalidatedException e) {
                done(() -> a.error(new IOException("Ключ хранилища стал недоступен после изменения блокировки экрана")));
            } catch(Exception e) {
                done(() -> a.error(new IOException("Операция с хранилищем не завершена. "+(e instanceof IOException && e.getMessage()!=null?e.getMessage():"Проверь доступ к файлу."))));
            }
        });
    }
    void done(Runnable action) {
        a.runOnUiThread(() -> {
            a.setBusy(false);
            if(!a.isDestroyed() && !a.isFinishing()) action.run();
        });
    }
}
