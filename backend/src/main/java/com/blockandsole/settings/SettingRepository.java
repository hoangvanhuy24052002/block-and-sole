package com.blockandsole.settings;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

interface SettingRepository extends JpaRepository<Setting, String> {

    List<Setting> findAllByPublicValueTrue();
}
