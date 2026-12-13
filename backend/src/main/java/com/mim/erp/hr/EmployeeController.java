package com.mim.erp.hr;

import com.mim.erp.common.ApiException;
import com.mim.erp.common.PdfKit;
import com.mim.erp.common.PictureStore;
import com.mim.erp.master.Shop;
import com.mim.erp.master.ShopRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/hr/employees")
public class EmployeeController {

    private final EmployeeRepository repo;
    private final ShopRepository shops;
    private final PictureStore pictures;

    public EmployeeController(EmployeeRepository repo, ShopRepository shops, PictureStore pictures) {
        this.pictures = pictures;
        this.repo = repo;
        this.shops = shops;
    }

    @GetMapping
    public List<Employee> list() { return repo.findAllByOrderByCode(); }

    @GetMapping("/{id}")
    public Employee one(@PathVariable UUID id) {
        return repo.findById(id).orElseThrow(() -> new ApiException("Employee not found"));
    }

    @GetMapping("/{id}/photo")
    public ResponseEntity<byte[]> photo(@PathVariable UUID id) {
        return pictures.response(PictureStore.Owner.EMPLOYEE, id, "PHOTO");
    }

    @Transactional
    @PostMapping
    public Employee create(@RequestBody Employee in) {
        if (in.getCode() == null || in.getCode().isBlank())
            throw new ApiException("Employee code is required");
        if (in.getName() == null || in.getName().isBlank())
            throw new ApiException("Employee name is required");
        in.setId(null);
        Employee saved = repo.saveAndFlush(in);
        pictures.save(PictureStore.Owner.EMPLOYEE, saved.getId(), "PHOTO", in.getPhoto());
        return saved;
    }

    @Transactional
    @PutMapping("/{id}")
    public Employee update(@PathVariable UUID id, @RequestBody Employee in) {
        Employee e = repo.findById(id).orElseThrow(() -> new ApiException("Employee not found"));
        e.setCode(in.getCode());
        e.setName(in.getName());
        e.setNameBn(in.getNameBn());
        e.setDesignation(in.getDesignation());
        e.setDesignationBn(in.getDesignationBn());
        e.setShopId(in.getShopId());
        e.setMobile(in.getMobile());
        e.setJoiningDate(in.getJoiningDate());
        e.setNid(in.getNid());
        e.setDob(in.getDob());
        e.setBloodGroup(in.getBloodGroup());
        e.setEmergencyContact(in.getEmergencyContact());
        e.setPresentAddress(in.getPresentAddress());
        e.setPermanentAddress(in.getPermanentAddress());
        e.setExitDate(in.getExitDate());
        e.setFatherName(in.getFatherName());
        e.setMotherName(in.getMotherName());
        e.setReligion(in.getReligion());
        e.setNationality(in.getNationality());
        e.setHeight(in.getHeight());
        e.setEducationalQualification(in.getEducationalQualification());
        e.setJobExperience(in.getJobExperience());
        e.setBasicSalary(in.getBasicSalary());
        e.setDailyConveyance(in.getDailyConveyance());
        e.setTransport(in.getTransport());
        e.setActive(in.isActive());
        e.setSalesperson(in.isSalesperson());
        pictures.save(PictureStore.Owner.EMPLOYEE, id, "PHOTO", in.getPhoto());
        return repo.save(e);
    }

    /** Printable one-page bio-data / profile sheet (A4); {@code lang=bn} prints Bangla. */
    @GetMapping(value = "/{id}/pdf", produces = "application/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable UUID id, @RequestParam(defaultValue = "en") String lang) {
        Employee e = repo.findById(id).orElseThrow(() -> new ApiException("Employee not found"));
        String shopName = e.getShopId() == null ? null
            : shops.findById(e.getShopId()).map(Shop::getName).orElse(null);
        boolean bn = PdfKit.isBn(lang);
        byte[] pdf = EmployeeProfilePdf.render(e, shopName,
            pictures.find(PictureStore.Owner.EMPLOYEE, id, "PHOTO"), bn);
        return ResponseEntity.ok()
            .header("Content-Disposition", "inline; filename=\"employee-" + e.getCode() + (bn ? "-bn" : "") + ".pdf\"")
            .body(pdf);
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable UUID id) {
        try { repo.deleteById(id); }
        catch (DataIntegrityViolationException ex) {
            throw new ApiException("Cannot delete — this employee has payroll records. Deactivate instead.");
        }
    }
}
