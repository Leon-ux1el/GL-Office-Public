package gl.office;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;

final class VaultBrowser {
    private static final int GRANT=33;
    private static final String[] CHILDREN={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE,Document.COLUMN_FLAGS};
    private final OfficeActivity activity;
    private final VaultUi vault;
    private final ContentResolver resolver;
    private Flow waiting;

    private enum Mode { FILE, DESTINATION, ACCESS }
    private static final class Flow {
        final Mode mode;
        final String original;
        final Runnable system;
        final Consumer<Uri> file;
        final Consumer<Folder> destination;
        Flow(Mode mode,String original,Runnable system,Consumer<Uri> file,Consumer<Folder> destination) {
            this.mode=mode; this.original=original; this.system=system; this.file=file; this.destination=destination;
        }
    }
    static final class Folder {
        final Uri tree;
        final String id,name;
        final Folder parent;
        final int modes;
        Folder(Uri tree,String id,String name,Folder parent,int modes) {
            this.tree=tree; this.id=id; this.name=name; this.parent=parent; this.modes=modes;
        }
        Uri uri() { return DocumentsContract.buildDocumentUriUsingTree(tree,id); }
        boolean writable() { return (modes&Intent.FLAG_GRANT_WRITE_URI_PERMISSION)!=0; }
        String label() {
            String local=VaultLocation.LOCAL_AUTHORITY.equals(tree.getAuthority())?VaultLocation.displayFolder(id):"";
            if(!local.isEmpty()) return local;
            return parent==null?name:parent.label()+" / "+name;
        }
    }
    private static final class Item {
        final String id,name,mime;
        final int flags;
        Item(String id,String name,String mime,int flags) { this.id=id; this.name=name; this.mime=mime; this.flags=flags; }
        boolean directory() { return Document.MIME_TYPE_DIR.equals(mime); }
    }

    VaultBrowser(OfficeActivity activity,VaultUi vault) {
        this.activity=activity; this.vault=vault; resolver=activity.getContentResolver();
    }
    void selectFile(Runnable system,Consumer<Uri> select) {
        roots(new Flow(Mode.FILE,"",system,select,null));
    }
    void selectFolder(String original,Runnable system,Consumer<Folder> select) {
        roots(new Flow(Mode.DESTINATION,original,system,null,select));
    }
    void manage() { roots(new Flow(Mode.ACCESS,"",null,null,null)); }

    private void connect(Flow flow) {
        waiting=flow;
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try { activity.startActivityForResult(intent,GRANT); }
        catch(android.content.ActivityNotFoundException e) {
            waiting=null;
            activity.error(new IOException("Android не открыл выбор папки",e));
        }
    }
    boolean result(int request,int result,Intent data) {
        if(request!=GRANT) return false;
        Flow flow=waiting; waiting=null;
        if(result!=Activity.RESULT_OK || data==null) return true;
        Uri tree=data.getData();
        int modes=data.getFlags()&(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if(tree==null || !"content".equals(tree.getScheme()) || !DocumentsContract.isTreeUri(tree)
                || (modes&Intent.FLAG_GRANT_READ_URI_PERMISSION)==0) {
            activity.error(new IOException("Android не выдал доступ к выбранной папке"));
            return true;
        }
        try { resolver.takePersistableUriPermission(tree,modes); }
        catch(SecurityException e) {
            activity.error(new IOException("Не удалось сохранить доступ к папке",e));
            return true;
        }
        if(flow==null) activity.status("Папка подключена. Открой меню хранилища.");
        else roots(flow);
        return true;
    }

    private void roots(Flow flow) {
        vault.job(() -> {
            List<Folder> folders=new ArrayList<>();
            for(UriPermission permission:resolver.getPersistedUriPermissions()) {
                Uri tree=permission.getUri();
                if(!permission.isReadPermission() || !DocumentsContract.isTreeUri(tree)) continue;
                String id=DocumentsContract.getTreeDocumentId(tree);
                int mode=Intent.FLAG_GRANT_READ_URI_PERMISSION;
                if(permission.isWritePermission()) mode|=Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                String name="Папка";
                try { name=info(DocumentsContract.buildDocumentUriUsingTree(tree,id)).name; }
                catch(IOException | RuntimeException ignored) { }
                folders.add(new Folder(tree,id,name,null,mode));
            }
            folders.sort(Comparator.comparing(Folder::label,String.CASE_INSENSITIVE_ORDER));
            vault.done(() -> showRoots(flow,folders));
        });
    }

    private void showRoots(Flow flow,List<Folder> folders) {
        List<String> labels=new ArrayList<>();
        List<Runnable> actions=new ArrayList<>();
        if(flow.mode==Mode.DESTINATION) {
            Folder preferred=null;
            for(Folder candidate:folders) {
                if(!candidate.writable() || !VaultLocation.LOCAL_AUTHORITY.equals(candidate.tree.getAuthority())
                        || !VaultLocation.containsFolder(candidate.id,flow.original)) continue;
                if(preferred==null || candidate.id.length()>preferred.id.length()) preferred=candidate;
            }
            if(preferred!=null) {
                Folder origin=new Folder(preferred.tree,flow.original,"Исходная папка",null,preferred.modes);
                labels.add("Исходная папка · "+origin.label());
                actions.add(() -> browse(flow,origin));
            }
        }
        for(Folder folder:folders) {
            labels.add(folder.label()+(folder.writable()?"":" · только чтение"));
            actions.add(() -> {
                if(flow.mode==Mode.ACCESS) disconnect(flow,folder);
                else if(flow.mode==Mode.DESTINATION && !folder.writable()) activity.status("Подключи папку с доступом на запись");
                else browse(flow,folder);
            });
        }
        labels.add("＋ Подключить папку");
        actions.add(() -> connect(flow));
        if(flow.system!=null) {
            labels.add(flow.mode==Mode.FILE?"Выбрать отдельный файл через Android":"Выбрать место через Android");
            actions.add(flow.system);
        }
        String title=flow.mode==Mode.FILE?"Файлы для скрытия":flow.mode==Mode.DESTINATION?"Куда восстановить":"Подключённые папки";
        vault.secure(new OfficeDialogs(activity).setTitle(title)
            .setItems(labels.toArray(new String[0]),(d,w) -> actions.get(w).run())
            .setNegativeButton("Закрыть",null).create());
    }

    private void disconnect(Flow flow,Folder folder) {
        vault.secure(new OfficeDialogs(activity).setTitle("Отключить папку?")
            .setMessage(folder.label()+"\nФайлы останутся в папке.")
            .setNegativeButton("Отмена",null).setPositiveButton("Отключить",(d,w) -> {
                vault.job(() -> {
                    resolver.releasePersistableUriPermission(folder.tree,folder.modes);
                    vault.done(() -> roots(flow));
                });
            }).create());
    }

    private void browse(Flow flow,Folder folder) {
        vault.job(() -> {
            Item current=info(folder.uri());
            List<Item> items=children(folder);
            items.removeIf(item -> !item.directory() &&
                (flow.mode==Mode.DESTINATION || (item.flags&Document.FLAG_VIRTUAL_DOCUMENT)!=0));
            items.sort(Comparator.comparing((Item item) -> !item.directory())
                .thenComparing(item -> item.name,String.CASE_INSENSITIVE_ORDER));
            boolean canSave=folder.writable() && (current.flags&Document.FLAG_DIR_SUPPORTS_CREATE)!=0;
            vault.done(() -> showFolder(flow,folder,items,canSave));
        });
    }

    private void showFolder(Flow flow,Folder folder,List<Item> items,boolean canSave) {
        List<String> labels=new ArrayList<>();
        List<Runnable> actions=new ArrayList<>();
        if(flow.mode==Mode.DESTINATION && canSave) {
            labels.add("✓ Сохранить в эту папку");
            actions.add(() -> flow.destination.accept(folder));
        }
        for(Item item:items) {
            labels.add(item.directory()?"▸ "+item.name:item.name);
            actions.add(() -> {
                if(item.directory()) browse(flow,new Folder(folder.tree,item.id,item.name,folder,folder.modes));
                else flow.file.accept(DocumentsContract.buildDocumentUriUsingTree(folder.tree,item.id));
            });
        }
        AlertDialog.Builder builder=new OfficeDialogs(activity).setTitle(folder.label())
            .setNegativeButton("Закрыть",null)
            .setNeutralButton("Назад",(d,w) -> {
                if(folder.parent==null) roots(flow); else browse(flow,folder.parent);
            });
        if(labels.isEmpty()) builder.setMessage(flow.mode==Mode.DESTINATION
            ?"Нет доступных папок для записи":"Нет доступных файлов");
        else builder.setItems(labels.toArray(new String[0]),(d,w) -> actions.get(w).run());
        vault.secure(builder.create());
    }

    private Item info(Uri document) throws IOException {
        try(Cursor cursor=resolver.query(document,CHILDREN,null,null,null)) {
            if(cursor!=null && cursor.moveToFirst()) return item(cursor);
        }
        throw new IOException("Папка недоступна. Проверь подключение или выбери её снова.");
    }
    private List<Item> children(Folder folder) throws IOException {
        Uri uri=DocumentsContract.buildChildDocumentsUriUsingTree(folder.tree,folder.id);
        List<Item> result=new ArrayList<>();
        try(Cursor cursor=resolver.query(uri,CHILDREN,null,null,null)) {
            if(cursor==null) throw new IOException("Не удалось прочитать содержимое папки");
            while(cursor.moveToNext()) {
                Item item=item(cursor);
                if(item.id!=null && !item.id.equals(folder.id)) result.add(item);
            }
        }
        return result;
    }
    private Item item(Cursor cursor) {
        String name=cursor.getString(1);
        return new Item(cursor.getString(0),name==null || name.isEmpty()?"Без имени":name,cursor.getString(2),cursor.getInt(3));
    }

    Uri create(Folder folder,String mime,String name) throws Exception {
        if(!folder.writable() || (info(folder.uri()).flags&Document.FLAG_DIR_SUPPORTS_CREATE)==0)
            throw new IOException("Нет доступа на запись в выбранную папку");
        Set<String> names=new HashSet<>(), ids=new HashSet<>();
        for(Item item:children(folder)) {
            names.add(item.name.toLowerCase(Locale.ROOT));
            ids.add(item.id);
        }
        Uri output=DocumentsContract.createDocument(resolver,folder.uri(),mime,VaultLocation.uniqueName(name,names));
        if(output==null) throw new IOException("Не удалось создать файл в выбранной папке");
        if(!Objects.equals(folder.tree.getAuthority(),output.getAuthority()) || !DocumentsContract.isDocumentUri(activity,output)
                || ids.contains(DocumentsContract.getDocumentId(output)))
            throw new IOException("Android не подтвердил создание нового файла");
        return output;
    }
}
