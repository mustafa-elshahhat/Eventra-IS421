package com.eventra.service;

import static com.eventra.service.BusinessException.Code.*;
import static com.eventra.service.ServiceChecks.*;

import java.util.List;

import com.eventra.dao.CategoryDAO;
import com.eventra.model.Category;
import com.eventra.util.Database;

public final class CategoryService {
    public record Details(long id, String name, String description) {
        static Details from(Category item) {
            return new Details(item.getId(), item.getName(), item.getDescription());
        }
    }

    public Details create(String name, String description) {
        return Database.inTransaction(em -> {
            CategoryDAO dao = new CategoryDAO(em);
            Category item = validate(() -> new Category(name, description));
            checkUnique(dao, item, null);
            dao.create(item);
            em.flush();
            return Details.from(item);
        });
    }

    public Details get(Long id) {
        return Database.withEntityManager(em ->
                Details.from(require(id, "Category", new CategoryDAO(em)::findById)));
    }

    public List<Details> list() {
        return Database.withEntityManager(em ->
                new CategoryDAO(em).findAll().stream().map(Details::from).toList());
    }

    public Details update(Long id, String name, String description) {
        return update(id, name, description, null);
    }

    public Details update(Long id, String name, String description, Details original) {
        return Database.inTransaction(em -> {
            CategoryDAO dao = new CategoryDAO(em);
            Category item = require(id, "Category", dao::findById);
            ServiceChecks.checkSnapshot(original, Details.from(item));
            validate(() -> {
                item.setName(name);
                item.setDescription(description);
                return item;
            });
            checkUnique(dao, item, id);
            return Details.from(item);
        });
    }

    private static void checkUnique(CategoryDAO dao, Category item, Long excludedId) {
        if (dao.nameExists(item.getName(), excludedId)) {
            throw new BusinessException(DUPLICATE, "A category with this name already exists.");
        }
    }

    public void delete(Long id) {
        Database.inTransaction(em -> {
            CategoryDAO dao = new CategoryDAO(em);
            Category item = require(id, "Category", dao::findById);
            if (dao.hasEvents(id)) {
                throw new BusinessException(DELETE_RESTRICTED, "This category still has events.");
            }
            dao.delete(item);
            return null;
        });
    }
}
