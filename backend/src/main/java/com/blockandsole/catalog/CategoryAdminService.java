package com.blockandsole.catalog;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.catalog.CatalogueAdminApi.AdminCategory;
import com.blockandsole.catalog.CatalogueAdminApi.CategoryInput;
import com.blockandsole.catalog.CatalogueAdminApi.CategorySnapshot;
import com.blockandsole.catalog.CatalogueAdminApi.Direction;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin category management. Categories have two levels, departments and their sub-categories, because
 * the storefront's navigation and addresses ({@code /women/running}) have two (D45). A category's path is
 * its parent's path plus its slug; renaming a department's slug moves its sub-categories' paths with it.
 * Every change is version-checked, audited and clears the catalogue caches after commit.
 */
@Service
public class CategoryAdminService {

    private static final String SELECT = """
            SELECT c.*,
                   (SELECT count(*) FROM product_category pc WHERE pc.category_id = c.id) AS product_count,
                   (SELECT count(*) FROM category k WHERE k.parent_id = c.id)::INT AS child_count
            FROM category c
            """;

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final CatalogueCache cache;
    private final SearchTextIndexer indexer;
    private final Clock clock;

    public CategoryAdminService(JdbcClient jdbc, AuditService audit, CatalogueCache cache, SearchTextIndexer indexer,
                                Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.cache = cache;
        this.indexer = indexer;
        this.clock = clock;
    }

    /** The whole tree in display order: each department followed by its sub-categories. */
    @Transactional(readOnly = true)
    public List<AdminCategory> tree() {
        return jdbc.sql(SELECT + """
                         LEFT JOIN category parent ON parent.id = c.parent_id
                        ORDER BY COALESCE(parent.position, c.position), COALESCE(parent.id, c.id),
                                 c.parent_id NULLS FIRST, c.position, c.id
                        """)
                .query(this::view).list();
    }

    @Transactional(readOnly = true)
    public AdminCategory get(long id) {
        return jdbc.sql(SELECT + " WHERE c.id = :id").param("id", id).query(this::view).optional()
                .orElseThrow(() -> ApiException.notFound("Category"));
    }

    @Transactional
    public AdminCategory create(CategoryInput in, long actorId) {
        String parentPath = parentPath(in.parentId(), null);
        String path = parentPath == null ? in.slug() : parentPath + "/" + in.slug();
        checkPathFree(path, null);
        int position = jdbc.sql("""
                        SELECT COALESCE(max(position) + 1, 0) FROM category
                        WHERE parent_id IS NOT DISTINCT FROM CAST(:parent AS BIGINT)
                        """)
                .param("parent", in.parentId()).query(Integer.class).single();
        long id;
        try {
            id = jdbc.sql("""
                            INSERT INTO category (parent_id, slug, path, name, description, position, featured, active,
                                                  created_at, updated_at, name_fr, description_fr)
                            VALUES (:parent, :slug, :path, :name, :description, :position, :featured, :active, :now, :now,
                                    :nameFr, :descriptionFr)
                            RETURNING id
                            """)
                    .param("parent", in.parentId()).param("slug", in.slug()).param("path", path)
                    .param("name", in.name().trim()).param("description", blankToNull(in.description()))
                    .param("position", position).param("featured", in.featured()).param("active", in.active())
                    .param("now", Timestamp.from(clock.instant()))
                    .param("nameFr", blankToNull(in.nameFr())).param("descriptionFr", blankToNull(in.descriptionFr()))
                    .query(Long.class).single();
        } catch (DuplicateKeyException e) {
            throw pathTaken();
        }
        AdminCategory created = get(id);
        audit.record(actorId, new Change("category.create", "category", id, "Created category " + path, null,
                snapshot(created)));
        cache.evictAll();
        return created;
    }

    @Transactional
    public AdminCategory update(long id, CategoryInput in, long actorId) {
        if (in.version() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.",
                    List.of(new FieldErrorDto("version", "NotNull", "The version you loaded is required.")));
        }
        AdminCategory current = lock(id, in.version());
        CategorySnapshot before = snapshot(current);
        if (in.parentId() != null && current.childCount() > 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.", List.of(new FieldErrorDto(
                    "parentId", "TooDeep", "A department with sub-categories cannot become a sub-category.")));
        }
        String parentPath = parentPath(in.parentId(), id);
        String newPath = parentPath == null ? in.slug() : parentPath + "/" + in.slug();
        boolean moved = !java.util.Objects.equals(current.parentId(), in.parentId());
        if (!newPath.equals(current.path())) {
            checkPathFree(newPath, id);
        }
        int position = current.position();
        if (moved) {
            position = jdbc.sql("""
                            SELECT COALESCE(max(position) + 1, 0) FROM category
                            WHERE parent_id IS NOT DISTINCT FROM CAST(:parent AS BIGINT)
                            """)
                    .param("parent", in.parentId()).query(Integer.class).single();
        }
        try {
            jdbc.sql("""
                            UPDATE category SET parent_id = :parent, slug = :slug, path = :path, name = :name,
                                   description = :description, position = :position, featured = :featured,
                                   active = :active, name_fr = :nameFr, description_fr = :descriptionFr,
                                   version = version + 1, updated_at = :now
                            WHERE id = :id
                            """)
                    .param("parent", in.parentId()).param("slug", in.slug()).param("path", newPath)
                    .param("name", in.name().trim()).param("description", blankToNull(in.description()))
                    .param("position", position).param("featured", in.featured()).param("active", in.active())
                    .param("now", Timestamp.from(clock.instant())).param("id", id)
                    .param("nameFr", blankToNull(in.nameFr())).param("descriptionFr", blankToNull(in.descriptionFr()))
                    .update();
            if (!newPath.equals(current.path())) {
                // Sub-categories follow their department's new path.
                jdbc.sql("""
                                UPDATE category SET path = :new || substr(path, length(:old) + 1), version = version + 1,
                                       updated_at = :now
                                WHERE parent_id = :id
                                """)
                        .param("new", newPath).param("old", current.path()).param("id", id)
                        .param("now", Timestamp.from(clock.instant())).update();
            }
        } catch (DuplicateKeyException e) {
            throw pathTaken();
        }
        AdminCategory updated = get(id);
        CategorySnapshot after = snapshot(updated);
        if (!before.equals(after)) {
            audit.record(actorId, new Change("category.update", "category", id, "Edited category " + updated.path(),
                    before, after));
        }
        if (!current.name().equals(updated.name()) || !java.util.Objects.equals(current.nameFr(), updated.nameFr())) {
            indexer.refreshCategory(id);
        }
        cache.evictAll();
        return updated;
    }

    /** Swaps the category with its neighbour among its siblings. At the top or bottom it stays put. */
    @Transactional
    public List<AdminCategory> move(long id, Direction direction, long actorId) {
        AdminCategory current = get(id);
        // Lock the siblings so two moves at once cannot leave duplicate positions.
        List<long[]> siblings = jdbc.sql("""
                        SELECT id, position FROM category WHERE parent_id IS NOT DISTINCT FROM CAST(:parent AS BIGINT)
                        ORDER BY position, id FOR UPDATE
                        """)
                .param("parent", current.parentId())
                .query((rs, n) -> new long[] {rs.getLong(1), rs.getLong(2)}).list();
        List<Long> order = new ArrayList<>(siblings.stream().map(s -> s[0]).toList());
        int index = order.indexOf(id);
        int target = direction == Direction.UP ? index - 1 : index + 1;
        if (target < 0 || target >= order.size()) {
            return tree();
        }
        order.set(index, order.get(target));
        order.set(target, id);
        Timestamp now = Timestamp.from(clock.instant());
        for (int i = 0; i < order.size(); i++) {
            // Positions are rewritten as 0..n-1, which also repairs any ties from older data.
            jdbc.sql("""
                            UPDATE category SET position = :p, version = version + 1, updated_at = :now
                            WHERE id = :id AND position <> :p
                            """)
                    .param("p", i).param("now", now).param("id", order.get(i)).update();
        }
        audit.record(actorId, new Change("category.move", "category", id,
                "Moved category " + current.path() + (direction == Direction.UP ? " up" : " down"),
                java.util.Map.of("position", index), java.util.Map.of("position", target)));
        cache.evictAll();
        return tree();
    }

    /** Only an empty category (no sub-categories, products or coupon) can be deleted; otherwise deactivate it. */
    @Transactional
    public void delete(long id, long version, long actorId) {
        AdminCategory current = lock(id, version);
        if (current.childCount() > 0) {
            throw new ApiException(ErrorCode.IN_USE, "This category has sub-categories. Delete or move them first.");
        }
        if (current.productCount() > 0) {
            throw new ApiException(ErrorCode.IN_USE, "This category has " + current.productCount()
                    + " product(s). Move them, or deactivate the category instead.");
        }
        boolean inCoupon = jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM coupon_target WHERE target_type = 'CATEGORY' AND target_id = :id)
                        """)
                .param("id", id).query(Boolean.class).single();
        if (inCoupon) {
            throw new ApiException(ErrorCode.IN_USE, "A coupon names this category. Deactivate it instead.");
        }
        jdbc.sql("DELETE FROM category WHERE id = :id").param("id", id).update();
        audit.record(actorId, new Change("category.delete", "category", id, "Deleted category " + current.path(),
                snapshot(current), null));
        cache.evictAll();
    }

    /** The parent's path, checking it exists and is a department. {@code self} cannot be its own parent. */
    private String parentPath(Long parentId, Long self) {
        if (parentId == null) {
            return null;
        }
        if (parentId.equals(self)) {
            throw parentError("A category cannot be inside itself.");
        }
        var parent = jdbc.sql("SELECT path, parent_id FROM category WHERE id = :id")
                .param("id", parentId)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getObject(2)})
                .optional().orElseThrow(() -> parentError("The parent category does not exist."));
        if (parent[1] != null) {
            throw parentError("Choose a department as the parent: categories have two levels.");
        }
        return (String) parent[0];
    }

    private void checkPathFree(String path, Long exceptId) {
        boolean taken = jdbc.sql("SELECT EXISTS (SELECT 1 FROM category WHERE path = :p AND id IS DISTINCT FROM CAST(:id AS BIGINT))")
                .param("p", path).param("id", exceptId).query(Boolean.class).single();
        if (taken) {
            throw pathTaken();
        }
    }

    private AdminCategory lock(long id, long version) {
        Long stored = jdbc.sql("SELECT version FROM category WHERE id = :id FOR UPDATE").param("id", id)
                .query(Long.class).optional().orElseThrow(() -> ApiException.notFound("Category"));
        if (stored != version) {
            throw BrandAdminService.stale();
        }
        return get(id);
    }

    private static CategorySnapshot snapshot(AdminCategory c) {
        return new CategorySnapshot(c.name(), c.slug(), c.path(), c.parentId(), c.description(), c.position(),
                c.featured(), c.active(), c.nameFr(), c.descriptionFr());
    }

    private AdminCategory view(ResultSet rs, int n) throws SQLException {
        Long parent = rs.getObject("parent_id", Long.class);
        return new AdminCategory(rs.getLong("id"), parent, rs.getString("slug"),
                rs.getString("path"), rs.getString("name"), rs.getString("description"), rs.getInt("position"),
                rs.getBoolean("featured"), rs.getBoolean("active"), rs.getLong("product_count"),
                rs.getInt("child_count"), rs.getLong("version"), rs.getTimestamp("updated_at").toInstant(),
                rs.getString("name_fr"), rs.getString("description_fr"));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static ApiException parentError(String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.",
                List.of(new FieldErrorDto("parentId", "Invalid", message)));
    }

    private static ApiException pathTaken() {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.",
                List.of(new FieldErrorDto("slug", "Taken", "Another category here already uses this web address.")));
    }
}
