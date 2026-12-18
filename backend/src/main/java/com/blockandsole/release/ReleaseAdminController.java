package com.blockandsole.release;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.release.ReleaseApi.AdminRelease;
import com.blockandsole.release.ReleaseApi.AdminReleasePage;
import com.blockandsole.release.ReleaseApi.ChangeState;
import com.blockandsole.release.ReleaseApi.ColourwayOption;
import com.blockandsole.release.ReleaseApi.CreateRelease;
import com.blockandsole.release.ReleaseApi.UpdateRelease;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Release management for staff with {@code product.manage} (D85). */
@RestController
@RequestMapping("/api/v1/admin/releases")
@PreAuthorize("hasAuthority('product.manage')")
@Tag(name = "Admin: releases")
class ReleaseAdminController {

    private final ReleaseAdminService releases;
    private final DrawService draws;

    ReleaseAdminController(ReleaseAdminService releases, DrawService draws) {
        this.releases = releases;
        this.draws = draws;
    }

    /** A draw's entries and results per size, and its audit trail. Staff never see or choose who wins in advance. */
    @GetMapping("/{id}/draw")
    ResponseEntity<DrawService.AdminDraw> draw(@PathVariable long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(releases.draw(id));
    }

    /** Runs a draw whose entries closed. Safe to repeat: a second run changes nothing. */
    @PostMapping("/{id}/draw")
    DrawService.RunResult run(@PathVariable long id) {
        return draws.run(id, CurrentUser.id());
    }

    @GetMapping
    ResponseEntity<AdminReleasePage> list(@RequestParam(defaultValue = "upcoming") String view,
                                          @RequestParam(required = false) String q,
                                          @RequestParam(defaultValue = "1") int page,
                                          @RequestParam(defaultValue = "20") int pageSize) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(releases.list(view, q, page, pageSize));
    }

    @GetMapping("/colourways")
    List<ColourwayOption> colourways(@RequestParam(defaultValue = "") String q) {
        return releases.colourways(q);
    }

    @GetMapping("/{id}")
    ResponseEntity<AdminRelease> get(@PathVariable long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(releases.get(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    AdminRelease create(@Valid @RequestBody CreateRelease body) {
        return releases.create(CurrentUser.id(), body);
    }

    @PutMapping("/{id}")
    AdminRelease update(@PathVariable long id, @Valid @RequestBody UpdateRelease body) {
        return releases.update(CurrentUser.id(), id, body);
    }

    @PostMapping("/{id}/delay")
    AdminRelease delay(@PathVariable long id, @Valid @RequestBody ChangeState body) {
        return releases.delay(CurrentUser.id(), id, body);
    }

    @PostMapping("/{id}/cancel")
    AdminRelease cancel(@PathVariable long id, @Valid @RequestBody ChangeState body) {
        return releases.cancel(CurrentUser.id(), id, body);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long id, @RequestParam int version) {
        releases.delete(CurrentUser.id(), id, version);
    }
}
