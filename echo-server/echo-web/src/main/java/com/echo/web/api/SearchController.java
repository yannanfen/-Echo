package com.echo.web.api;

import com.echo.app.search.AskAnswer;
import com.echo.app.search.SearchHit;
import com.echo.app.search.SearchService;
import com.echo.common.ApiResponse;
import com.echo.common.ErrorCode;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 检索与问答接口。 */
@RestController
@RequestMapping(value = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
public class SearchController {

    private final SearchService searchService;

    public SearchController(SearchService searchService) {
        this.searchService = searchService;
    }

    public record AskRequest(String question, Integer limit) {
    }

    @GetMapping("/search")
    public ApiResponse<List<SearchHit>> search(@RequestParam("q") String q,
                                               @RequestParam(value = "from", required = false) Long from,
                                               @RequestParam(value = "to", required = false) Long to,
                                               @RequestParam(value = "limit", defaultValue = "20") int limit) {
        return ApiResponse.ok(searchService.search(q, from, to, limit));
    }

    @PostMapping("/ask")
    public ApiResponse<AskAnswer> ask(@RequestBody AskRequest request) {
        if (request == null || request.question() == null || request.question().isBlank()) {
            return ApiResponse.fail(ErrorCode.BAD_REQUEST, "问题不能为空", null);
        }
        return ApiResponse.ok(searchService.ask(request.question(), request.limit()));
    }

    @PostMapping("/meetings/{id}/index")
    public ApiResponse<Map<String, String>> reindex(@PathVariable("id") String meetingId) {
        searchService.indexMeeting(meetingId);
        return ApiResponse.ok(Map.of("status", "queued", "meetingId", meetingId));
    }
}
