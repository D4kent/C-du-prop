package fr.aymeric.coupdebalai;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Parcourt tout le stockage partagé (/storage/emulated/0) et range les fichiers par catégorie.
 * Résultat : un texte JSON lu ensuite par la page.
 */
class Scanner {
    interface Progress { void say(String msg); }

    static final long DAY = 24L * 3600 * 1000;
    static final long BIG = 50L * 1024 * 1024;       // « gros fichier » à partir de 50 Mo
    static final long DUP_MIN = 50L * 1024;          // doublons : on ignore les fichiers de moins de 50 Ko

    // Dossiers « officiels » d'Android qu'on ne supprime jamais même vides
    static final Set<String> KEEP = new HashSet<>(Arrays.asList(
            "android", "dcim", "download", "pictures", "music", "movies", "documents", "alarms",
            "notifications", "podcasts", "ringtones", "audiobooks", "recordings"));
    static final Set<String> TEMP_EXT = new HashSet<>(Arrays.asList(
            "tmp", "temp", "log", "crdownload", "part", "partial", "dmp"));

    // Les listes de chaque catégorie
    final JSONArray apk = new JSONArray(), temp = new JSONArray(), trash = new JSONArray(),
            thumbs = new JSONArray(), empty = new JSONArray(), big = new JSONArray(),
            shots = new JSONArray(), oldDl = new JSONArray();
    final Map<String, JSONArray> wa = new LinkedHashMap<>();
    final Map<Long, List<File>> bySize = new HashMap<>();
    final long now = System.currentTimeMillis();
    String rootPath;
    int count = 0;
    Progress prog;

    static String run(File root, Progress p) throws Exception {
        Scanner s = new Scanner();
        s.prog = p;
        s.rootPath = root.getAbsolutePath();
        p.say("Analyse des dossiers…");
        s.walk(root, 0, false);
        p.say("Recherche des doublons…");
        JSONArray dupes = s.findDupes();
        return s.build(dupes);
    }

    static JSONObject item(File f) throws Exception {
        JSONObject o = new JSONObject();
        o.put("p", f.getAbsolutePath());
        o.put("s", f.isDirectory() ? 0 : f.length());
        o.put("m", f.lastModified());
        return o;
    }

    static String ext(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase(Locale.ROOT);
    }

    /**
     * Parcours récursif. Renvoie true si le dossier ne contient aucun fichier (même dans ses sous-dossiers).
     * inThumbs = on est dans un dossier .thumbnails
     */
    boolean walk(File dir, int depth, boolean inThumbs) throws Exception {
        String path = dir.getAbsolutePath();
        if (path.equals(rootPath + "/Android/data") || path.equals(rootPath + "/Android/obb")) return false;
        File[] kids = dir.listFiles();
        if (kids == null) return false; // illisible : on n'y touche pas
        boolean isEmpty = true;
        List<File> emptyKids = new ArrayList<>();
        for (File f : kids) {
            String name = f.getName();
            if (f.isDirectory()) {
                boolean t = inThumbs || name.equalsIgnoreCase(".thumbnails");
                boolean e = walk(f, depth + 1, t);
                if (e) emptyKids.add(f); else isEmpty = false;
            } else {
                isEmpty = false;
                file(f, name, inThumbs);
            }
        }
        // Si ce dossier n'est pas vide, ses sous-dossiers vides sont listés un par un.
        // S'il est vide, c'est lui qui sera listé par son parent (on garde le plus haut).
        boolean keep = depth == 0 || (depth == 1 && KEEP.contains(dir.getName().toLowerCase(Locale.ROOT)))
                || path.startsWith(rootPath + "/Android");
        if (!isEmpty || keep) {
            for (File e : emptyKids) {
                boolean protectedKid = depth == 0 && KEEP.contains(e.getName().toLowerCase(Locale.ROOT));
                if (!protectedKid && !e.getAbsolutePath().startsWith(rootPath + "/Android")) empty.put(item(e));
            }
            return keep ? false : isEmpty;
        }
        return true;
    }

    void file(File f, String name, boolean inThumbs) throws Exception {
        if (++count % 400 == 0) prog.say(count + " fichiers analysés…\n" + f.getParent().replace(rootPath, ""));
        long size = f.length();
        if (name.equals(".nomedia") || size == 0) return;
        String e = ext(name);
        String p = f.getAbsolutePath();
        long age = now - f.lastModified();

        if (inThumbs) { thumbs.put(item(f)); return; }
        if (name.startsWith(".trashed-")) { trash.put(item(f)); return; }
        if (e.equals("apk") || e.equals("apks") || e.equals("xapk")) apk.put(item(f));
        else if (TEMP_EXT.contains(e) || name.endsWith("~")) temp.put(item(f));

        if (size >= BIG) big.put(item(f));
        if (size >= DUP_MIN) bySize.computeIfAbsent(size, k -> new ArrayList<>()).add(f);

        String low = p.toLowerCase(Locale.ROOT);
        if (low.contains("/screenshots/") && age > 30 * DAY) shots.put(item(f));
        if (p.startsWith(rootPath + "/Download/") && age > 90 * DAY) oldDl.put(item(f));

        // WhatsApp (et WhatsApp Business) : …/WhatsApp/Media/WhatsApp Images/… etc.
        int m = p.indexOf("/Media/");
        if (m > 0 && (low.contains("/whatsapp/media/") || low.contains("/whatsapp business/media/"))) {
            String rest = p.substring(m + 7);
            int slash = rest.indexOf('/');
            if (slash > 0) {
                String key = waKey(rest.substring(0, slash));
                wa.computeIfAbsent(key, k -> new JSONArray()).put(item(f));
            }
        }
    }

    static String waKey(String folder) {
        String f = folder.toLowerCase(Locale.ROOT);
        if (f.contains("statuses")) return "Statuts";
        if (f.contains("voice")) return "Messages vocaux";
        if (f.contains("video note")) return "Bulles vidéo";
        if (f.contains("image")) return "Photos";
        if (f.contains("video")) return "Vidéos";
        if (f.contains("audio")) return "Audios";
        if (f.contains("document")) return "Documents";
        if (f.contains("gif")) return "GIF";
        if (f.contains("sticker")) return "Stickers";
        return "Autres";
    }

    /** Doublons : même taille → même empreinte rapide → même empreinte complète (MD5). */
    JSONArray findDupes() throws Exception {
        JSONArray out = new JSONArray();
        int done = 0;
        for (List<File> same : bySize.values()) {
            if (same.size() < 2) continue;
            Map<String, List<File>> quick = new HashMap<>();
            for (File f : same) {
                String h = quickHash(f);
                if (h != null) quick.computeIfAbsent(h, k -> new ArrayList<>()).add(f);
            }
            for (List<File> g : quick.values()) {
                if (g.size() < 2) continue;
                Map<String, List<File>> full = new HashMap<>();
                for (File f : g) {
                    // Au-delà de 300 Mo, l'empreinte rapide (début + milieu + fin) suffit
                    String h = f.length() > 300L * 1024 * 1024 ? "big" : fullHash(f);
                    if (h != null) full.computeIfAbsent(h, k -> new ArrayList<>()).add(f);
                }
                for (List<File> d : full.values()) {
                    if (d.size() < 2) continue;
                    // Le premier de la liste est celui qu'on garde :
                    // d'abord les fichiers hors WhatsApp / Download, puis le plus ancien.
                    d.sort(Comparator.comparingInt(Scanner::rank).thenComparingLong(File::lastModified));
                    JSONArray grp = new JSONArray();
                    for (File f : d) grp.put(item(f));
                    out.put(grp);
                }
            }
            if (++done % 50 == 0) prog.say("Recherche des doublons… " + out.length() + " trouvés");
        }
        return out;
    }

    static int rank(File f) {
        String p = f.getAbsolutePath().toLowerCase(Locale.ROOT);
        if (p.contains("/dcim/camera/")) return 0;
        if (p.contains("whatsapp") || p.contains("/download/")) return 2;
        return 1;
    }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    static String quickHash(File f) {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            MessageDigest md = MessageDigest.getInstance("MD5");
            long len = r.length();
            byte[] buf = new byte[16384];
            long[] spots = {0, Math.max(0, len / 2 - 8192), Math.max(0, len - 16384)};
            for (long s : spots) {
                r.seek(s);
                int n = r.read(buf);
                if (n > 0) md.update(buf, 0, n);
            }
            return hex(md.digest());
        } catch (Exception e) { return null; }
    }

    static String fullHash(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            return hex(md.digest());
        } catch (Exception e) { return null; }
    }

    /** Supprime un dossier seulement s'il ne contient aucun fichier (sous-dossiers vides compris). */
    static boolean deleteEmptyTree(File dir) {
        File[] kids = dir.listFiles();
        if (kids == null) return false;
        for (File k : kids) {
            if (!k.isDirectory()) return false;
            if (!deleteEmptyTree(k)) return false;
        }
        return dir.delete();
    }

    JSONObject group(String id, String sec, String title, String desc, boolean def, JSONArray items) throws Exception {
        JSONObject g = new JSONObject();
        g.put("id", id); g.put("sec", sec); g.put("title", title); g.put("desc", desc);
        g.put("def", def); g.put("items", items);
        return g;
    }

    String build(JSONArray dupes) throws Exception {
        JSONArray groups = new JSONArray();
        groups.put(group("apk", "junk", "Fichiers d'installation (APK)", "Applis déjà installées ou téléchargées : inutiles après installation.", true, apk));
        groups.put(group("temp", "junk", "Fichiers temporaires et journaux", "Téléchargements interrompus, .tmp, .log…", true, temp));
        groups.put(group("trash", "junk", "Corbeille", "Fichiers déjà mis à la corbeille, en attente de suppression.", true, trash));
        groups.put(group("thumbs", "junk", "Miniatures", "Aperçus d'images recréés automatiquement si besoin.", true, thumbs));
        groups.put(group("empty", "junk", "Dossiers vides", "Dossiers qui ne contiennent aucun fichier.", true, empty));
        groups.put(group("dupes", "big", "Doublons", "Le premier de chaque groupe est gardé, les copies sont cochées.", true, dupes));
        groups.put(group("big", "big", "Gros fichiers (plus de 50 Mo)", "À vérifier un par un : rien n'est coché d'office.", false, big));
        for (Map.Entry<String, JSONArray> e : wa.entrySet())
            groups.put(group("wa_" + e.getKey(), "wa", "WhatsApp – " + e.getKey(), "Médias reçus et envoyés (déjà sauvegardés si tu as activé la sauvegarde WhatsApp).", false, e.getValue()));
        groups.put(group("shots", "wa", "Captures d'écran de plus de 30 jours", "", false, shots));
        groups.put(group("olddl", "wa", "Téléchargements de plus de 90 jours", "Fichiers du dossier Download pas modifiés depuis 3 mois.", false, oldDl));
        JSONObject o = new JSONObject();
        o.put("root", rootPath);
        o.put("count", count);
        o.put("groups", groups);
        return o.toString();
    }
}
