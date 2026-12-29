package gl.office;

import java.util.Locale;
import java.util.Set;

final class VaultLocation {
    static final String LOCAL_AUTHORITY="com.android.externalstorage.documents";
    static final String DOWNLOADS="primary:Download";

    private VaultLocation() { }

    static boolean validDocumentId(String id) {
        if(id==null || id.length()>1024) return false;
        int separator=id.indexOf(':');
        if(separator<1 || !id.substring(0,separator).matches("[a-zA-Z0-9_-]+")) return false;
        String path=id.substring(separator+1);
        if(path.isEmpty()) return true;
        for(String segment:path.split("/",-1))
            if(segment.isEmpty() || ".".equals(segment) || "..".equals(segment) || segment.indexOf(0)>=0) return false;
        return true;
    }

    static String parent(String id) {
        if(!validDocumentId(id)) return "";
        int separator=id.indexOf(':');
        if(separator==id.length()-1) return "";
        int slash=id.lastIndexOf('/');
        return slash<0?id.substring(0,separator+1):id.substring(0,slash);
    }

    static boolean containsFolder(String root,String folder) {
        if(!validDocumentId(root) || !validDocumentId(folder)) return false;
        return root.equals(folder) || folder.startsWith(root.endsWith(":")?root:root+"/");
    }

    static String uniqueName(String name,Set<String> lowerCaseNames) {
        if(!lowerCaseNames.contains(name.toLowerCase(Locale.ROOT))) return name;
        int dot=name.lastIndexOf('.');
        String base=dot>0?name.substring(0,dot):name;
        String extension=dot>0?name.substring(dot):"";
        for(int index=1;;index++) {
            String candidate=base+" ("+index+")"+extension;
            if(!lowerCaseNames.contains(candidate.toLowerCase(Locale.ROOT))) return candidate;
        }
    }

    static String displayFolder(String id) {
        if(!validDocumentId(id)) return "";
        int separator=id.indexOf(':');
        String volume=id.substring(0,separator), path=id.substring(separator+1);
        String label="primary".equalsIgnoreCase(volume)?"Внутренняя память":volume;
        return path.isEmpty()?label:label+" / "+path.replace("/"," / ");
    }
}
