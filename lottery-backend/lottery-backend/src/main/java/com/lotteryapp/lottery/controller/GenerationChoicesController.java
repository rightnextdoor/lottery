package com.lotteryapp.lottery.controller;

import com.lotteryapp.lottery.dto.common.ApiResponse;
import com.lotteryapp.lottery.dto.ticketgen.request.*;
import com.lotteryapp.lottery.dto.ticketgen.response.GenerationChoicesResponse;
import com.lotteryapp.lottery.service.GenerationChoicesService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController @RequiredArgsConstructor
@RequestMapping("/api/generation-choices")
public class GenerationChoicesController {
    private final GenerationChoicesService choices;

    @PostMapping("/get")
    public ApiResponse<GenerationChoicesResponse> get(@Valid @RequestBody GetGenerationChoicesRequest request) {
        return ApiResponse.ok("Generation choices loaded", choices.get(request.gameModeId()));
    }
    @PostMapping("/update")
    public ApiResponse<GenerationChoicesResponse> update(@Valid @RequestBody GenerateBatchRequest request) {
        return ApiResponse.ok("Generation choices saved", choices.update(request));
    }
    @PostMapping("/reset")
    public ApiResponse<GenerationChoicesResponse> reset(@Valid @RequestBody GetGenerationChoicesRequest request) {
        return ApiResponse.ok("Generation choices reset", choices.reset(request.gameModeId()));
    }
}
