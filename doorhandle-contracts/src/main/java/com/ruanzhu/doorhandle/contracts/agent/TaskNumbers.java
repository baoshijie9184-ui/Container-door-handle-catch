package com.ruanzhu.doorhandle.contracts.agent;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** A batch retains its numeric suffix throughout upload, detection and human verification. */
public final class TaskNumbers {
    private static final Pattern NUMBER=Pattern.compile("(SC|JC|FJ|JY)(?:-R([1-9][0-9]{0,5}))?-([0-9]{1,19})", Pattern.CASE_INSENSITIVE);
    private TaskNumbers() {}

    public static String format(String stage,long sequence) {
        if (stage==null || !stage.matches("SC|JC|FJ|JY") || sequence<=0) throw new IllegalArgumentException("Invalid business number");
        String canonical="JY".equals(stage)?"FJ":stage;
        return canonical+"-"+String.format(Locale.ROOT,"%03d",sequence);
    }
    public static String normalize(String value) {
        if (value==null) return null;
        var m=NUMBER.matcher(value.strip());
        if (!m.matches()) return null;
        String rawStage=m.group(1).toUpperCase(Locale.ROOT),round=m.group(2);
        String stage="JY".equals(rawStage)?"FJ":rawStage;
        if (round!=null && ("SC".equals(stage)||"1".equals(round))) return null;
        try {
            String simple=format(stage,Long.parseLong(m.group(3)));
            return round==null?simple:stage+"-R"+round+simple.substring(2);
        } catch (IllegalArgumentException invalid) {return null;}
    }
    public static String collectionForUpload(String upload) {
        String normalized = normalize(upload);
        if (normalized == null || !normalized.startsWith("SC-"))
            throw new IllegalArgumentException("Invalid upload number");
        return "CJ" + normalized.substring(2);
    }

    public static String uploadForCollection(String collection) {
        if (collection == null || !collection.strip().toUpperCase(Locale.ROOT).startsWith("CJ-")) return null;
        String number = normalize("SC" + collection.strip().substring(2));
        return number != null && number.startsWith("SC-") ? number : null;
    }

    public static String suffix(String number) {
        String normalized=normalize(number);
        if (normalized==null) throw new IllegalArgumentException("Invalid batch reference");
        return normalized.substring(normalized.lastIndexOf('-')+1);
    }
    public static String detection(String batch,long round) {
        if (round<1 || round>999999) throw new IllegalArgumentException("Invalid detection round");
        return "JC"+(round==1?"":"-R"+round)+"-"+suffix(batch);
    }

    public static String legacyVerification(String value) {
        String normalized = normalize(value);
        return normalized != null && normalized.startsWith("FJ-") ? "JY" + normalized.substring(2) : null;
    }

    public static String display(String value) {
        if (value == null) return null;
        String normalized = normalize(value);
        return normalized == null ? value : normalized;
    }

    public static List<String> lookupVariants(String value) {
        String normalized = normalize(value);
        if (normalized == null) return List.of();
        String legacy = legacyVerification(normalized);
        return legacy == null ? List.of(normalized) : List.of(normalized, legacy);
    }

    public static boolean sameReference(String left, String right) {
        if (left == null || right == null) return false;
        String normalizedLeft = normalize(left);
        String normalizedRight = normalize(right);
        return normalizedLeft != null && normalizedLeft.equals(normalizedRight);
    }
}
