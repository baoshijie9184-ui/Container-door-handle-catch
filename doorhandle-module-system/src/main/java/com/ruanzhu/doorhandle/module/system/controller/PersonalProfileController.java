package com.ruanzhu.doorhandle.module.system.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.ruanzhu.doorhandle.common.Result;
import com.ruanzhu.doorhandle.module.system.service.PersonalProfileService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class PersonalProfileController {
    private final PersonalProfileService service;
    public PersonalProfileController(PersonalProfileService service){this.service=service;}
    @GetMapping("/personal-profile") @PreAuthorize("hasRole('INSPECTOR')")
    public Result<?> mine(){return Result.success(service.mine());}
    @GetMapping("/profile-change-requests")
    public Result<?> list(@RequestParam(defaultValue="mine") String scope,@RequestParam(required=false) String status,
                          @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size){return Result.success(service.list(scope,status,page,size));}
    @GetMapping("/profile-change-requests/{id}")
    public Result<?> get(@PathVariable String id){return Result.success(service.get(id));}
    @PostMapping("/profile-change-requests") @PreAuthorize("hasRole('INSPECTOR')")
    public Result<?> apply(@RequestBody JsonNode body){return Result.success(service.apply(service.body(body,PersonalProfileService.Apply.class)));}
    @PostMapping("/profile-change-requests/{id}/decision") @PreAuthorize("hasRole('SUPERVISOR')")
    public Result<?> decide(@PathVariable String id,@RequestBody JsonNode body){return Result.success(service.decide(id,service.body(body,PersonalProfileService.Decide.class)));}
    @PostMapping("/profile-change-requests/{id}/withdraw") @PreAuthorize("hasRole('INSPECTOR')")
    public Result<?> withdraw(@PathVariable String id,@RequestBody JsonNode body){return Result.success(service.withdraw(id,service.body(body,PersonalProfileService.Withdraw.class)));}
}
