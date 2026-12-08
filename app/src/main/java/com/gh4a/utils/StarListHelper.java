package com.gh4a.utils;

import com.gh4a.ServiceFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.reactivex.Single;
import retrofit2.Response;
import retrofit2.http.Body;
import retrofit2.http.POST;

/**
 * Access to the user's star lists ("Lists" on github.com), which are only available
 * through the GraphQL API.
 */
public class StarListHelper {
    public interface GraphQlService {
        @POST("/graphql")
        Single<Response<Map<String, Object>>> query(@Body Map<String, Object> request);
    }

    public static class StarList {
        public final String id;
        public final String name;
        public final boolean containsRepository;

        StarList(String id, String name, boolean containsRepository) {
            this.id = id;
            this.name = name;
            this.containsRepository = containsRepository;
        }
    }

    public static class StarListState {
        public final String repositoryId;
        public final List<StarList> lists;

        StarListState(String repositoryId, List<StarList> lists) {
            this.repositoryId = repositoryId;
            this.lists = lists;
        }
    }

    private static final String ITEMS_FRAGMENT =
            "nodes { ... on Repository { id } } pageInfo { hasNextPage endCursor }";

    private static final String LISTS_QUERY = "query($owner: String!, $name: String!) {"
            + " repository(owner: $owner, name: $name) { id }"
            + " viewer { lists(first: 100) { nodes { id name"
            + " items(first: 100) { " + ITEMS_FRAGMENT + " } } } } }";

    private static final String MORE_ITEMS_QUERY = "query($id: ID!, $cursor: String!) {"
            + " node(id: $id) { ... on UserList {"
            + " items(first: 100, after: $cursor) { " + ITEMS_FRAGMENT + " } } } }";

    private static final String UPDATE_MUTATION = "mutation($itemId: ID!, $listIds: [ID!]!) {"
            + " updateUserListsForItem(input: { itemId: $itemId, listIds: $listIds }) {"
            + " lists { id } } }";

    private StarListHelper() {
    }

    /**
     * Loads the viewer's star lists, sorted by name, and whether each contains the repository.
     */
    public static Single<StarListState> loadLists(String owner, String repoName) {
        return Single.fromCallable(() -> {
            Map<String, Object> variables = new HashMap<>();
            variables.put("owner", owner);
            variables.put("name", repoName);
            Map<String, Object> data = execute(LISTS_QUERY, variables);

            String repositoryId = (String) child(data, "repository").get("id");
            List<StarList> lists = new ArrayList<>();
            for (Object node : children(child(child(data, "viewer"), "lists"), "nodes")) {
                if (!(node instanceof Map)) {
                    continue;
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> list = (Map<String, Object>) node;
                String listId = (String) list.get("id");
                Map<String, Object> items = child(list, "items");
                boolean contains = containsRepository(items, repositoryId);
                while (!contains && hasNextPage(items)) {
                    Map<String, Object> pageVariables = new HashMap<>();
                    pageVariables.put("id", listId);
                    pageVariables.put("cursor", child(items, "pageInfo").get("endCursor"));
                    items = child(child(execute(MORE_ITEMS_QUERY, pageVariables), "node"), "items");
                    contains = containsRepository(items, repositoryId);
                }
                lists.add(new StarList(listId, (String) list.get("name"), contains));
            }
            Collections.sort(lists, (a, b) -> a.name.compareToIgnoreCase(b.name));
            return new StarListState(repositoryId, lists);
        });
    }

    /**
     * Sets the star lists the repository belongs to. Lists not contained in listIds
     * no longer contain the repository afterwards.
     */
    public static Single<Boolean> updateLists(String repositoryId, List<String> listIds) {
        return Single.fromCallable(() -> {
            Map<String, Object> variables = new HashMap<>();
            variables.put("itemId", repositoryId);
            variables.put("listIds", listIds);
            Map<String, Object> payload =
                    child(execute(UPDATE_MUTATION, variables), "updateUserListsForItem");

            // Make sure GitHub actually applied the change
            Set<String> actualListIds = new HashSet<>();
            for (Object node : children(payload, "lists")) {
                Object id = node instanceof Map ? ((Map<?, ?>) node).get("id") : null;
                if (id instanceof String) {
                    actualListIds.add((String) id);
                }
            }
            if (!actualListIds.equals(new HashSet<>(listIds))) {
                throw new IOException("GitHub did not apply the change: requested "
                        + listIds.size() + " list(s), repository is now in "
                        + actualListIds.size() + " list(s)");
            }
            return true;
        });
    }

    private static Map<String, Object> execute(String query, Map<String, Object> variables)
            throws IOException {
        Map<String, Object> request = new HashMap<>();
        request.put("query", query);
        request.put("variables", variables);
        GraphQlService service = ServiceFactory.get(GraphQlService.class, true);
        Response<Map<String, Object>> httpResponse = service.query(request).blockingGet();
        String scopes = httpResponse.headers().get("X-OAuth-Scopes");
        Map<String, Object> response = ApiHelpers.throwOnFailure(httpResponse);

        Object errors = response != null ? response.get("errors") : null;
        if (errors instanceof List && !((List<?>) errors).isEmpty()) {
            Object error = ((List<?>) errors).get(0);
            Object message = error instanceof Map ? ((Map<?, ?>) error).get("message") : error;
            throw new IOException(message
                    + (scopes != null ? " (token scopes: " + scopes + ")" : ""));
        }
        return child(response, "data");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> child(Map<String, Object> map, String key)
            throws IOException {
        Object value = map != null ? map.get(key) : null;
        if (!(value instanceof Map)) {
            throw new IOException("Unexpected GraphQL response, '" + key + "' missing");
        }
        return (Map<String, Object>) value;
    }

    private static List<?> children(Map<String, Object> map, String key) {
        Object value = map.get(key);
        return value instanceof List ? (List<?>) value : Collections.emptyList();
    }

    private static boolean containsRepository(Map<String, Object> items, String repositoryId) {
        for (Object node : children(items, "nodes")) {
            if (node instanceof Map && repositoryId.equals(((Map<?, ?>) node).get("id"))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasNextPage(Map<String, Object> items) throws IOException {
        return Boolean.TRUE.equals(child(items, "pageInfo").get("hasNextPage"));
    }
}
