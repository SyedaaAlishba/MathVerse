package com.mathverse.security;

import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/** Focused authorization coverage routes for Phase 6 hardening tests. */
public final class AuthorizationHardeningRoutes {

    private AuthorizationHardeningRoutes() {
    }

    public record Route(String name, HttpMethod method, String path, String json, boolean multipart, boolean confirmMultipart) {
        public boolean unsafe() {
            return method != HttpMethod.GET;
        }
    }

    public static List<Route> adminRoutes() {
        String teamId = UUID.randomUUID().toString();
        String competitionId = UUID.randomUUID().toString();
        String roundId = UUID.randomUUID().toString();
        String questionId = UUID.randomUUID().toString();
        String tieBreakId = UUID.randomUUID().toString();
        String validQuestion = validQuestionJson(roundId);

        return List.of(
                new Route("admin audit logs", HttpMethod.GET, "/api/v1/admin/audit-logs", null, false, false),
                new Route("admin monitoring", HttpMethod.GET, "/api/v1/admin/monitoring", null, false, false),
                new Route("admin teams list", HttpMethod.GET, "/api/v1/admin/teams", null, false, false),
                new Route("admin team status", HttpMethod.PATCH, "/api/v1/admin/teams/" + teamId + "/status",
                        "{\"status\":\"ACTIVE\"}", false, false),
                new Route("admin team password reset", HttpMethod.POST, "/api/v1/admin/teams/" + teamId + "/password-reset",
                        "{\"newTemporaryPassword\":\"ValidPass1!\",\"reason\":\"Authorization coverage\"}", false, false),
                new Route("admin team import preview", HttpMethod.POST, "/api/v1/admin/teams/import/preview",
                        null, true, false),
                new Route("admin team import confirm", HttpMethod.POST, "/api/v1/admin/teams/import/confirm",
                        null, true, true),
                new Route("admin competition status", HttpMethod.PUT, "/api/v1/admin/competitions/status",
                        "{\"status\":\"ACTIVE\"}", false, false),
                new Route("admin competition create", HttpMethod.POST, "/api/v1/admin/competitions",
                        "{\"name\":\"Authorization Cup\"}", false, false),
                new Route("admin rounds list", HttpMethod.GET, "/api/v1/admin/rounds", null, false, false),
                new Route("admin round read", HttpMethod.GET, "/api/v1/admin/rounds/" + roundId, null, false, false),
                new Route("admin round start", HttpMethod.POST, "/api/v1/admin/rounds/" + roundId + "/start",
                        null, false, false),
                new Route("admin round timer adjustment", HttpMethod.POST, "/api/v1/admin/rounds/" + roundId + "/timer-adjustment",
                        "{\"adjustmentSeconds\":1,\"reason\":\"Authorization coverage\"}", false, false),
                new Route("admin round pause", HttpMethod.POST, "/api/v1/admin/rounds/" + roundId + "/pause",
                        "{\"reason\":\"Authorization coverage\"}", false, false),
                new Route("admin round resume", HttpMethod.POST, "/api/v1/admin/rounds/" + roundId + "/resume",
                        null, false, false),
                new Route("admin round close rejected", HttpMethod.POST, "/api/v1/admin/rounds/" + roundId + "/close",
                        null, false, false),
                new Route("admin round questions list", HttpMethod.GET, "/api/v1/admin/rounds/" + roundId + "/questions",
                        null, false, false),
                new Route("admin round question create", HttpMethod.POST, "/api/v1/admin/rounds/" + roundId + "/questions",
                        validQuestion, false, false),
                new Route("admin round questions validate", HttpMethod.POST, "/api/v1/admin/rounds/" + roundId + "/validate-questions",
                        null, false, false),
                new Route("admin results competition overview", HttpMethod.GET,
                        "/api/v1/admin/results/competitions/" + competitionId + "/overview", null, false, false),
                new Route("admin results round", HttpMethod.GET,
                        "/api/v1/admin/results/competitions/" + competitionId + "/rounds/" + roundId, null, false, false),
                new Route("admin results team round detail", HttpMethod.GET,
                        "/api/v1/admin/results/competitions/" + competitionId + "/rounds/" + roundId + "/teams/" + teamId,
                        null, false, false),
                new Route("admin question create", HttpMethod.POST, "/api/v1/admin/questions", validQuestion, false, false),
                new Route("admin question update", HttpMethod.PUT, "/api/v1/admin/questions/" + questionId,
                        validQuestion, false, false),
                new Route("admin question patch", HttpMethod.PATCH, "/api/v1/admin/questions/" + questionId,
                        validQuestion, false, false),
                new Route("admin question ready", HttpMethod.POST, "/api/v1/admin/questions/" + questionId + "/ready",
                        null, false, false),
                new Route("admin questions publish super over", HttpMethod.POST, "/api/v1/admin/questions/publish-super-over",
                        null, false, false),
                new Route("admin question archive", HttpMethod.DELETE, "/api/v1/admin/questions/" + questionId,
                        null, false, false),
                new Route("admin super over create", HttpMethod.POST, "/api/v1/admin/super-over", "{}", false, false),
                new Route("admin super over start question", HttpMethod.POST, "/api/v1/admin/super-over/" + tieBreakId + "/start-question",
                        null, false, false),
                new Route("admin super over pause", HttpMethod.POST, "/api/v1/admin/super-over/" + tieBreakId + "/pause",
                        null, false, false),
                new Route("admin super over resume", HttpMethod.POST, "/api/v1/admin/super-over/" + tieBreakId + "/resume",
                        null, false, false),
                new Route("admin super over recover pause cause", HttpMethod.POST,
                        "/api/v1/admin/super-over/" + tieBreakId + "/recover-pause-cause",
                        "{\"pauseCause\":\"INDEPENDENT\"}", false, false),
                new Route("admin super over read", HttpMethod.GET, "/api/v1/admin/super-over/" + tieBreakId, null, false, false),
                new Route("admin super over resolve", HttpMethod.POST, "/api/v1/admin/super-over/" + tieBreakId + "/resolve",
                        "{\"resolutionNote\":\"Authorization coverage\",\"winnerTeamId\":\"" + UUID.randomUUID() + "\"}",
                        false, false),
                new Route("admin super over import template", HttpMethod.GET,
                        "/api/v1/admin/super-over/questions/import/template", null, false, false),
                new Route("admin super over import preview", HttpMethod.POST,
                        "/api/v1/admin/super-over/questions/import/preview", null, true, false),
                new Route("admin super over import confirm", HttpMethod.POST,
                        "/api/v1/admin/super-over/questions/import/confirm", null, true, true)
        );
    }

    public static List<Route> teamRoutes() {
        String roundId = UUID.randomUUID().toString();
        String questionId = UUID.randomUUID().toString();
        String tieBreakQuestionId = UUID.randomUUID().toString();
        return List.of(
                new Route("team round questions", HttpMethod.GET, "/api/v1/team/rounds/" + roundId + "/questions",
                        null, false, false),
                new Route("team round submission", HttpMethod.POST,
                        "/api/v1/team/rounds/" + roundId + "/questions/" + questionId + "/submissions",
                        "{\"selectedOptionId\":\"" + UUID.randomUUID() + "\"}", false, false),
                new Route("team leaderboard", HttpMethod.GET, "/api/v1/team/leaderboard", null, false, false),
                new Route("team dashboard", HttpMethod.GET, "/api/v1/team/dashboard", null, false, false),
                new Route("team state", HttpMethod.GET, "/api/v1/team/state", null, false, false),
                new Route("team results", HttpMethod.GET, "/api/v1/team/results", null, false, false),
                new Route("team competition", HttpMethod.GET, "/api/v1/team/competition", null, false, false),
                new Route("team super over", HttpMethod.GET, "/api/v1/team/super-over", null, false, false),
                new Route("team super over current", HttpMethod.GET, "/api/v1/team/super-over/questions/current",
                        null, false, false),
                new Route("team super over submission", HttpMethod.POST,
                        "/api/v1/team/super-over/questions/" + tieBreakQuestionId + "/submissions",
                        "{\"selectedOptionId\":\"" + UUID.randomUUID() + "\"}", false, false)
        );
    }

    static List<Route> allProtectedRoutes() {
        java.util.ArrayList<Route> routes = new java.util.ArrayList<>(adminRoutes());
        routes.addAll(teamRoutes());
        return routes;
    }

    public static MockHttpServletRequestBuilder request(Route route) {
        if (route.multipart()) {
            MockMultipartHttpServletRequestBuilder builder = multipart(route.path());
            builder.file(new MockMultipartFile("file", "teams.csv", "text/csv", "x".getBytes(StandardCharsets.UTF_8)));
            if (route.confirmMultipart()) {
                builder.param("token", "authorization-coverage-token");
            }
            return builder;
        }

        MockHttpServletRequestBuilder builder = org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .request(route.method(), route.path());
        if (route.json() != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(route.json());
        }
        return builder;
    }

    private static String validQuestionJson(String roundId) {
        return """
                {
                  "roundId": "%s",
                  "questionScope": "MAIN",
                  "questionText": "What is 2 + 2?",
                  "contentFormat": "PLAIN_TEXT",
                  "mediaUrl": null,
                  "mediaAltText": null,
                  "difficulty": "EASY",
                  "points": 100,
                  "options": [
                    {"optionLabel":"A","optionText":"1","contentFormat":"PLAIN_TEXT","mediaUrl":null,"mediaAltText":null,"isCorrect":false},
                    {"optionLabel":"B","optionText":"2","contentFormat":"PLAIN_TEXT","mediaUrl":null,"mediaAltText":null,"isCorrect":false},
                    {"optionLabel":"C","optionText":"4","contentFormat":"PLAIN_TEXT","mediaUrl":null,"mediaAltText":null,"isCorrect":true},
                    {"optionLabel":"D","optionText":"8","contentFormat":"PLAIN_TEXT","mediaUrl":null,"mediaAltText":null,"isCorrect":false}
                  ]
                }
                """.formatted(roundId);
    }
}
