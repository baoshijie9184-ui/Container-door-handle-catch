package com.ruanzhu.doorhandle.contracts.agent;

import java.util.Locale;
/** Public business references. Canonical storage keys never change. */
public final class TaskNumbers {
    private TaskNumbers() {}
    public static String format(String stage,long sequence) {
        if(!stage.matches("SC|JC|JY")||sequence<=0)throw new IllegalArgumentException("Invalid business number");
        return stage+"-"+String.format(Locale.ROOT,"%03d",sequence);
    }
    public static String normalize(String value) {
        if(value==null||!value.strip().matches("(?i)(SC|JC|JY)-[0-9]{1,19}"))return null;
        String text=value.strip().toUpperCase(Locale.ROOT);
        try {return format(text.substring(0,2),Long.parseLong(text.substring(3)));}
        catch(IllegalArgumentException invalid){return null;}
    }
}
