UPDATE aml_tkf_volume_alert
SET alert_type = 'TKF_VOLUME_NEW_CLIENT'
WHERE alert_type LIKE 'TKF!_VOLUME!_%!_NEW!_CLIENT' ESCAPE '!';

UPDATE aml_tkf_volume_alert
SET alert_type = 'TKF_VOLUME_EXISTING_CLIENT'
WHERE alert_type LIKE 'TKF!_VOLUME!_%!_EXISTING!_CLIENT' ESCAPE '!';

UPDATE aml_tkf_volume_alert
SET alert_type = 'TKF_VOLUME_YEARLY'
WHERE alert_type LIKE 'TKF!_VOLUME!_%!_YEARLY' ESCAPE '!';
