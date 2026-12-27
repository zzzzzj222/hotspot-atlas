package io.hotspots;

import io.hotspots.SignatureFilter.Actor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
public class HotspotApi {
    private final Catalog catalog;
    private final Inbox inbox;

    HotspotApi(Catalog catalog,Inbox inbox) {
        this.catalog=catalog; this.inbox=inbox;
    }

    @GetMapping("/health")
    Map<String,String> health() { return Map.of("status","UP"); }

    @GetMapping("/v1/sources")
    List<Catalog.Source> sources() { return catalog.sources(); }

    @GetMapping("/v1/briefing")
    Briefing briefing() { return catalog.briefing(); }

    @GetMapping("/v1/snapshot")
    Catalog.RankedSnapshot snapshot(@RequestParam(defaultValue="24") @Min(1) @Max(CatalogRetention.HOURS) int hours) {
        return catalog.snapshot(hours);
    }

    @GetMapping("/v1/locations")
    List<Catalog.LocationCount> locations(@RequestParam(defaultValue="") @Size(max=48) String source,
                                          @RequestParam(defaultValue="") @Size(max=100) String keyword,
                                          @RequestParam(defaultValue="") @Size(max=40) String category,
                                          @RequestParam(defaultValue="72") @Min(1) @Max(CatalogRetention.HOURS) int hours,
                                          @RequestParam(defaultValue="hot") @Pattern(regexp="hot|rising|latest|surge|coverage|new") String sort) {
        return catalog.locations(source,keyword,category,hours,sort);
    }

    @GetMapping("/v1/hotspots")
    Catalog.Page list(@RequestParam(defaultValue="") @Size(max=48) String source,
                      @RequestParam(defaultValue="") @Size(max=100) String keyword,
                      @RequestParam(defaultValue="") @Size(max=40) String category,
                      @RequestParam(defaultValue="72") @Min(1) @Max(CatalogRetention.HOURS) int hours,
                      @RequestParam(defaultValue="hot") @Pattern(regexp="hot|rising|latest|surge|coverage|new") String sort,
                      @RequestParam(defaultValue="1") @Min(1) int page,
                      @RequestParam(defaultValue="30") @Min(1) @Max(100) int size,
                      @RequestParam(defaultValue="") @Pattern(regexp="|[a-f0-9]{64}") String id,
                      @RequestParam(required=false) @Pattern(regexp="[a-z0-9-]{1,48}") String location) {
        return catalog.find(source,keyword,"",category,hours,sort,page,size,id,location);
    }

    @GetMapping("/v1/hotspots/{id}/history")
    List<Catalog.Point> history(@PathVariable @Pattern(regexp="[a-f0-9]{64}") String id) {
        return catalog.history(id);
    }

    @GetMapping("/v1/subscriptions")
    List<Inbox.Subscription> listRules(@RequestAttribute Actor actor) { return inbox.subscriptions(actor); }

    @PostMapping("/v1/subscriptions/preview")
    Catalog.Page preview(@Valid @RequestBody Inbox.Rule rule) {
        inbox.validate(rule);
        return catalog.find(rule.source(),rule.keyword(),rule.exclude(),"",72,
                rule.trigger().equals("rising") ? "rising" : "latest",1,10,"");
    }

    @PostMapping("/v1/subscriptions")
    Inbox.Subscription create(@RequestAttribute Actor actor,@Valid @RequestBody Inbox.Rule rule) {
        return inbox.save(actor,null,rule);
    }

    @PostMapping("/v1/subscriptions/{id}")
    Inbox.Subscription update(@RequestAttribute Actor actor,@PathVariable String id,@Valid @RequestBody Inbox.Rule rule) {
        return inbox.save(actor,id,rule);
    }

    @DeleteMapping("/v1/subscriptions/{id}")
    Map<String,Boolean> remove(@RequestAttribute Actor actor,@PathVariable String id) {
        inbox.remove(actor,id);
        return Map.of("success",true);
    }

    @GetMapping("/v1/alerts")
    Inbox.Alerts alerts(@RequestAttribute Actor actor,@RequestParam(defaultValue="1") @Min(1) int page,
                        @RequestParam(defaultValue="30") @Min(1) @Max(100) int size,
                        @RequestParam(defaultValue="9223372036854775807") @Positive long before) {
        return inbox.alerts(actor,page,size,before);
    }

    @PostMapping("/v1/alerts/{id}/read")
    Map<String,Boolean> read(@RequestAttribute Actor actor,@PathVariable String id) {
        inbox.read(actor,id);
        return Map.of("success",true);
    }

    @PostMapping("/v1/alerts/read-all")
    Map<String,Boolean> readAll(@RequestAttribute Actor actor) {
        inbox.read(actor,null);
        return Map.of("success",true);
    }

    @ExceptionHandler(Missing.class)
    ResponseEntity<?> missing() {
        return ResponseEntity.status(404).body(Map.of("message","该记录不存在或已不可访问"));
    }

    @ExceptionHandler({IllegalArgumentException.class, org.springframework.web.bind.MethodArgumentNotValidException.class,
        org.springframework.web.method.annotation.HandlerMethodValidationException.class,
        org.springframework.http.converter.HttpMessageNotReadableException.class})
    ResponseEntity<?> invalid() {
        return ResponseEntity.badRequest().body(Map.of("message","请检查筛选或订阅条件"));
    }
}
