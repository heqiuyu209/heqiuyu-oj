package top.hcode.hoj.manager.oj;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;
import top.hcode.hoj.pojo.entity.problem.Tag;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Component
public class ProblemTagCatalog {
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;

    public ProblemTagCatalog(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.namedJdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    public void normalizePublicTag(Tag tag) {
        tag.setName(cleanName(tag.getName()));
        if (tag.getName().isEmpty()) {
            throw new IllegalArgumentException("标签名称不能为空");
        }
        jdbc.query("SELECT a.tag_name, (SELECT MIN(c.id) FROM tag_classification c WHERE c.oj='ME'"
                        + " AND c.name COLLATE utf8mb4_0900_as_ci=a.group_name) AS classification_id"
                        + " FROM problem_tag_name_alias a WHERE a.alias_name=?",
                row -> {
                    Number classificationId = (Number) row.getObject("classification_id");
                    tag.setName(row.getString("tag_name")).setOj("ME")
                            .setTcid(classificationId == null ? null : classificationId.longValue());
                }, tag.getName());
    }

    public Set<Long> resolveProblemTags(List<Tag> tags, String source) {
        if (tags == null || tags.isEmpty()) {
            return Collections.emptySet();
        }
        List<Long> existingIds = tags.stream().map(Tag::getId).filter(id -> id != null).collect(Collectors.toList());
        Map<Long, Long> redirects = redirects(existingIds);
        Set<Long> result = new LinkedHashSet<>();
        for (Tag tag : tags) {
            if (tag.getId() != null) {
                result.add(redirects.getOrDefault(tag.getId(), tag.getId()));
            } else if (!cleanName(tag.getName()).isEmpty()) {
                result.add(findOrCreate(tag, source));
            }
        }
        return result;
    }

    public List<Long> resolveFilterIds(List<Long> ids) {
        Map<Long, Long> redirects = redirects(ids);
        return ids.stream().map(id -> redirects.getOrDefault(id, id)).distinct().collect(Collectors.toList());
    }

    public Map<Long, String> publicTagNamesById() {
        return publicTagNamesById(null);
    }

    public Map<Long, String> publicTagNamesById(Collection<Long> ids) {
        if (ids!=null && ids.isEmpty()) return Collections.emptyMap();
        String subset=ids==null ? "" : " IN ("+String.join(",",Collections.nCopies(ids.size(),"?"))+")";
        List<Object> args=new java.util.ArrayList<>();
        if (ids!=null) { args.addAll(ids); args.addAll(ids); }
        return jdbc.query("SELECT t.id,t.name FROM tag t WHERE t.gid IS NULL"
                        + " AND NOT EXISTS (SELECT 1 FROM problem_tag_redirect r WHERE r.old_tid=t.id)"
                        + (ids==null?"":" AND t.id"+subset)
                        + " UNION ALL SELECT r.old_tid,t.name FROM problem_tag_redirect r"
                        + " JOIN tag t ON t.id=r.tag_id WHERE t.gid IS NULL"+(ids==null?"":" AND r.old_tid"+subset),
                rows -> {
                    Map<Long, String> names = new HashMap<>();
                    while (rows.next()) {
                        names.put(rows.getLong(1), rows.getString(2));
                    }
                    return names;
                },args.toArray());
    }

    public void addSearchMetadata(List<Tag> tags) {
        if (tags.isEmpty()) {
            return;
        }
        Map<Long, Tag> selected = tags.stream().collect(Collectors.toMap(Tag::getId, tag -> tag));
        Map<String, Set<Long>> parameters = Collections.singletonMap("ids", selected.keySet());
        namedJdbc.query("SELECT t.id,a.alias_name FROM tag t JOIN problem_tag_name_alias a ON a.tag_name=t.public_name"
                        + " WHERE t.id IN (:ids) AND a.alias_name<>a.tag_name ORDER BY a.alias_name",
                parameters, row -> {
                    selected.get(row.getLong("id")).getAliases().add(row.getString("alias_name"));
                });
        namedJdbc.query("SELECT old_tid,tag_id FROM problem_tag_redirect WHERE tag_id IN (:ids) ORDER BY old_tid",
                parameters, row -> {
                    selected.get(row.getLong("tag_id")).getLegacyIds().add(row.getLong("old_tid"));
                });
    }

    private Map<Long, Long> redirects(Collection<Long> ids) {
        Map<Long, Long> result = new HashMap<>();
        if (!ids.isEmpty()) {
            namedJdbc.query("SELECT old_tid,tag_id FROM problem_tag_redirect WHERE old_tid IN (:ids)",
                    Collections.singletonMap("ids", ids), row -> {
                        result.put(row.getLong("old_tid"), row.getLong("tag_id"));
                    });
        }
        return result;
    }

    private long findOrCreate(Tag tag, String source) {
        tag.setName(cleanName(tag.getName())).setOj(source);
        if (tag.getGid() == null) {
            normalizePublicTag(tag);
        }
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO tag(name,color,oj,gid,tcid) VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE id=LAST_INSERT_ID(id)",
                    Statement.RETURN_GENERATED_KEYS);
            statement.setString(1, tag.getName());
            statement.setString(2, tag.getColor());
            statement.setString(3, tag.getOj());
            statement.setObject(4, tag.getGid());
            statement.setObject(5, tag.getTcid());
            return statement;
        }, key);
        Number id = key.getKey();
        if (id == null) {
            throw new IllegalStateException("无法取得题目标签 ID");
        }
        return id.longValue();
    }

    private String cleanName(String name) {
        return name == null ? "" : WHITESPACE.matcher(name).replaceAll(" ").trim();
    }
}
