package top.hcode.hoj.remote;

import org.jsoup.nodes.*;
import java.util.*;
import java.util.regex.*;

/** Public profile text is never sufficient evidence of an authenticated source identity. */
public final class RemoteSessionIdentity {
    private static final String CODEFORCES_PROFILE = ".lang-chooser a[href^=/profile/]";
    private static final Pattern CODEFORCES_PROFILE_PATH =
            Pattern.compile("^/profile/([A-Za-z0-9_.-]{1,64})(?:\\?locale=en)?$");

    private RemoteSessionIdentity(){}

    public static final class CodeforcesNavigation {
        public final String owner;
        public final boolean signedOut;
        public final boolean logoutLink;
        public final boolean headerProfile;
        public final int profileLinks;
        public final int recognizedHandles;

        private CodeforcesNavigation(String owner, boolean signedOut, boolean logoutLink, boolean headerProfile,
                                     int profileLinks, int recognizedHandles) {
            this.owner = owner;
            this.signedOut = signedOut;
            this.logoutLink = logoutLink;
            this.headerProfile = headerProfile;
            this.profileLinks = profileLinks;
            this.recognizedHandles = recognizedHandles;
        }
    }

    public static CodeforcesNavigation codeforcesNavigation(Document document) {
        List<Element> links = document.select(CODEFORCES_PROFILE);
        Set<String> handles = new HashSet<>();
        for (Element link : links) {
            Matcher match = CODEFORCES_PROFILE_PATH.matcher(link.attr("href"));
            if (match.matches() && match.group(1).equalsIgnoreCase(link.text().trim())) {
                handles.add(match.group(1).toLowerCase(Locale.ROOT));
            }
        }
        boolean logout = !document.select(".lang-chooser a[href^=/logout]").isEmpty();
        boolean signedOut = !logout && !document.select(
                ".lang-chooser a[href=/enter], .lang-chooser a[href^='/enter?'], form[action=/enter], form#enterForm").isEmpty();
        Element header = document.getElementById("header");
        // The first-party header links to the signed-in account even when no logout link is rendered.
        boolean headerProfile = header != null && links.size() == 1 && header.select(CODEFORCES_PROFILE).contains(links.get(0));
        String owner = handles.size() == 1 && (logout || (headerProfile && !signedOut))
                ? handles.iterator().next() : null;
        return new CodeforcesNavigation(owner, signedOut, logout, headerProfile, links.size(), handles.size());
    }

    public static void require(String platform,String expected,Document document) {
        if("NOWCODER".equals(platform)){
            if(!Objects.equals(expected,NowCoderPage.authenticatedOwner(document)))throw new RemoteSourceFailure(RemoteSourceFailure.Kind.AUTH_REQUIRED);
            return;
        }
        if ("CODEFORCES".equals(platform)) {
            String owner = codeforcesNavigation(document).owner;
            if (owner == null || !owner.equalsIgnoreCase(expected)) {
                throw new RemoteSourceFailure(RemoteSourceFailure.Kind.AUTH_REQUIRED);
            }
            return;
        }
        if (!"ATCODER".equals(platform)) throw new RemoteSourceFailure(RemoteSourceFailure.Kind.FORMAT_CHANGED);
        Set<String> handles=new HashSet<>();
        boolean logout=!document.select("form[action=/logout][method=post], form[action=/logout][method=POST]").isEmpty();
        for(Element name:document.select("#navbar-collapse .navbar-right .username")) {
            String handle=name.text().trim();if(handle.matches("[A-Za-z0-9_]{1,32}"))handles.add(handle.toLowerCase(Locale.ROOT));
        }
        if(!logout || handles.size()!=1)throw new RemoteSourceFailure(RemoteSourceFailure.Kind.AUTH_REQUIRED);
        if(expected==null || !handles.contains(expected.toLowerCase(Locale.ROOT)))throw new RemoteSourceFailure(RemoteSourceFailure.Kind.AUTH_REQUIRED);
    }
}
