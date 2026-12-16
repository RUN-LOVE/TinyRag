package com.tinyrag.chat;

import com.tinyrag.auth.AuthFilter;
import com.tinyrag.db.ConversationMapper.ConversationRow;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/workspaces/{workspaceId}/conversations")
class ConversationController {
    private final ChatHistory history;

    ConversationController(ChatHistory history) {
        this.history = history;
    }

    @GetMapping
    List<ConversationRow> list(@PathVariable String workspaceId, HttpServletRequest request) {
        return history.list(workspaceId, AuthFilter.current(request).id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ConversationRow create(@PathVariable String workspaceId, HttpServletRequest request) {
        try {
            return history.create(workspaceId, AuthFilter.current(request).id);
        } catch (ChatRequestException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, exception.getMessage());
        }
    }

    @GetMapping("/{conversationId}/messages")
    List<ChatHistory.Message> messages(@PathVariable String workspaceId, @PathVariable String conversationId,
                                       HttpServletRequest request) {
        try {
            return history.messages(workspaceId, AuthFilter.current(request).id, conversationId);
        } catch (ChatRequestException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, exception.getMessage());
        }
    }
}
