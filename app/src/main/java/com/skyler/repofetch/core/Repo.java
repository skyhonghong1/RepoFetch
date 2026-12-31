package com.skyler.repofetch.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class Repo {
    public final String owner, name, fullName, description, language;
    public final int stars;

    public Repo(String owner, String name, String description, String language, int stars) {
        this.owner = owner; this.name = name; this.fullName = owner + "/" + name;
        this.description = description == null ? "" : description;
        this.language = language == null ? "" : language;
        this.stars = stars;
    }

    private int score(String k) {
        String f = fullName.toLowerCase(Locale.ROOT), n = name.toLowerCase(Locale.ROOT);
        if (f.equals(k) || n.equals(k)) return 6;
        if (f.startsWith(k) || n.startsWith(k)) return 5;
        if (n.contains(k)) return 4;
        if (f.contains(k)) return 3;
        if (description.toLowerCase(Locale.ROOT).contains(k)) return 2;
        if (language.toLowerCase(Locale.ROOT).contains(k)) return 1;
        return 0;
    }

    /** 匹配度降序，同分 Star 降序，再按原顺序（稳定排序）。 */
    public static List<Repo> rank(List<Repo> all, String keyword) {
        final String k = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        if (k.isEmpty()) return new ArrayList<>(all);
        List<Repo> hit = new ArrayList<>();
        for (Repo r : all) if (r.score(k) > 0) hit.add(r);
        Collections.sort(hit, (a, b) -> {
            int c = Integer.compare(b.score(k), a.score(k));
            return c != 0 ? c : Integer.compare(b.stars, a.stars);
        });
        return hit;
    }
}
