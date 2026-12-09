-- Senior Citizen Financial Beneficiary System (MySQL 5.7+ / MariaDB 10.3+). Import into an empty database.
SET NAMES utf8mb4;
CREATE TABLE senior_citizens(
 senior_id INT AUTO_INCREMENT PRIMARY KEY,
 id_number VARCHAR(40) NOT NULL UNIQUE,
 first_name VARCHAR(60) NOT NULL, middle_name VARCHAR(60) NOT NULL DEFAULT '', last_name VARCHAR(60) NOT NULL,
 birth_date DATE NOT NULL, gender ENUM('Male','Female') NOT NULL,
 address VARCHAR(255) NOT NULL, barangay VARCHAR(80) NOT NULL,
 contact_number VARCHAR(20) NOT NULL, email VARCHAR(120) NULL,
 photo MEDIUMTEXT NULL,
 registration_date DATE NOT NULL,
 account_status ENUM('PENDING','ACTIVE','INACTIVE','ARCHIVED') NOT NULL DEFAULT 'PENDING',
 verified_at DATETIME NULL,
 UNIQUE KEY uq_person(first_name,middle_name,last_name,birth_date),
 KEY(barangay)) ENGINE=InnoDB;
CREATE TABLE accounts(
 account_id INT AUTO_INCREMENT PRIMARY KEY,
 role ENUM('ADMIN','SENIOR') NOT NULL,
 username VARCHAR(120) NOT NULL UNIQUE, email VARCHAR(120) NULL,
 full_name VARCHAR(180) NOT NULL, password_hash VARCHAR(255) NOT NULL,
 senior_id INT NULL UNIQUE, active TINYINT NOT NULL DEFAULT 1,
 failed_logins INT NOT NULL DEFAULT 0, locked_until DATETIME NULL,
 reset_hash CHAR(64) NULL, reset_expires DATETIME NULL, reset_tries INT NOT NULL DEFAULT 0,
 FOREIGN KEY(senior_id) REFERENCES senior_citizens(senior_id)) ENGINE=InnoDB;
CREATE TABLE sessions(
 token_hash CHAR(64) PRIMARY KEY, account_id INT NOT NULL,
 created_at DATETIME NOT NULL, expires_at DATETIME NOT NULL,
 FOREIGN KEY(account_id) REFERENCES accounts(account_id) ON DELETE CASCADE) ENGINE=InnoDB;
CREATE TABLE programs(
 program_id INT AUTO_INCREMENT PRIMARY KEY,
 name VARCHAR(120) NOT NULL UNIQUE, amount DECIMAL(12,2) NOT NULL,
 requirements TEXT NULL, min_age INT NOT NULL DEFAULT 60,
 start_date DATE NOT NULL, end_date DATE NOT NULL,
 status ENUM('OPEN','CLOSED') NOT NULL DEFAULT 'OPEN') ENGINE=InnoDB;
CREATE TABLE applications(
 application_id INT AUTO_INCREMENT PRIMARY KEY,
 senior_id INT NOT NULL, program_id INT NOT NULL,
 status ENUM('PENDING','UNDER_VERIFICATION','APPROVED','REJECTED','RELEASED') NOT NULL DEFAULT 'PENDING',
 remarks VARCHAR(500) NULL, applied_at DATETIME NOT NULL, updated_at DATETIME NOT NULL,
 UNIQUE KEY uq_app(senior_id,program_id),
 FOREIGN KEY(senior_id) REFERENCES senior_citizens(senior_id),
 FOREIGN KEY(program_id) REFERENCES programs(program_id)) ENGINE=InnoDB;
CREATE TABLE application_history(
 history_id INT AUTO_INCREMENT PRIMARY KEY, application_id INT NOT NULL,
 status VARCHAR(30) NOT NULL, remarks VARCHAR(500) NULL, account_id INT NOT NULL, created_at DATETIME NOT NULL,
 FOREIGN KEY(application_id) REFERENCES applications(application_id),
 FOREIGN KEY(account_id) REFERENCES accounts(account_id)) ENGINE=InnoDB;
CREATE TABLE transactions(
 transaction_id INT AUTO_INCREMENT PRIMARY KEY,
 application_id INT NOT NULL, senior_id INT NOT NULL, program_id INT NOT NULL,
 amount DECIMAL(12,2) NOT NULL, transaction_date DATE NOT NULL,
 method ENUM('Cash','Check','Bank Transfer','E-Wallet') NOT NULL,
 status ENUM('RELEASED','VOIDED') NOT NULL DEFAULT 'RELEASED',
 admin_id INT NOT NULL, remarks VARCHAR(500) NULL,
 active_key INT NULL UNIQUE,  -- equals application_id while RELEASED: blocks double payment
 FOREIGN KEY(application_id) REFERENCES applications(application_id),
 FOREIGN KEY(senior_id) REFERENCES senior_citizens(senior_id),
 FOREIGN KEY(program_id) REFERENCES programs(program_id),
 FOREIGN KEY(admin_id) REFERENCES accounts(account_id)) ENGINE=InnoDB;
CREATE TABLE discount_categories(
 category_id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(100) NOT NULL UNIQUE, description VARCHAR(500) NULL) ENGINE=InnoDB;
CREATE TABLE discounts(
 discount_id INT AUTO_INCREMENT PRIMARY KEY, category_id INT NOT NULL, title VARCHAR(150) NOT NULL,
 percentage DECIMAL(5,2) NOT NULL, details TEXT NULL, legal_basis VARCHAR(200) NULL, active TINYINT NOT NULL DEFAULT 1,
 FOREIGN KEY(category_id) REFERENCES discount_categories(category_id)) ENGINE=InnoDB;
CREATE TABLE establishments(
 establishment_id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(150) NOT NULL UNIQUE,
 address VARCHAR(255) NULL, contact VARCHAR(40) NULL, active TINYINT NOT NULL DEFAULT 1) ENGINE=InnoDB;
CREATE TABLE discount_records(
 record_id INT AUTO_INCREMENT PRIMARY KEY, senior_id INT NOT NULL, discount_id INT NOT NULL, establishment_id INT NOT NULL,
 record_date DATE NOT NULL, gross_amount DECIMAL(12,2) NOT NULL, discount_amount DECIMAL(12,2) NOT NULL,
 reference_no VARCHAR(60) NOT NULL, remarks VARCHAR(500) NULL,
 UNIQUE KEY uq_receipt(establishment_id,reference_no),
 FOREIGN KEY(senior_id) REFERENCES senior_citizens(senior_id),
 FOREIGN KEY(discount_id) REFERENCES discounts(discount_id),
 FOREIGN KEY(establishment_id) REFERENCES establishments(establishment_id)) ENGINE=InnoDB;
CREATE TABLE notifications(
 notification_id INT AUTO_INCREMENT PRIMARY KEY, senior_id INT NULL,  -- NULL = announcement for everyone
 title VARCHAR(150) NOT NULL, message TEXT NOT NULL, created_at DATETIME NOT NULL,
 FOREIGN KEY(senior_id) REFERENCES senior_citizens(senior_id)) ENGINE=InnoDB;
CREATE TABLE activity_logs(
 log_id INT AUTO_INCREMENT PRIMARY KEY, account_id INT NOT NULL, action VARCHAR(100) NOT NULL,
 details VARCHAR(500) NULL, created_at DATETIME NOT NULL,
 FOREIGN KEY(account_id) REFERENCES accounts(account_id)) ENGINE=InnoDB;

-- Reference data (verify against current Philippine issuances before use)
INSERT INTO discount_categories(name,description) VALUES
 ('Health','Medicines, medical and dental services'),('Transportation','Public transport fares'),
 ('Food, Lodging and Recreation','Restaurants, hotels, leisure'),('Basic Goods and Utilities','Groceries, water, electricity'),
 ('Funeral','Funeral and burial services');
INSERT INTO discounts(category_id,title,percentage,details,legal_basis) VALUES
 (1,'Medicines and medical services',20,'20% discount and VAT exemption for the exclusive use of the senior citizen.','RA 9994'),
 (2,'Land, air and sea fares',20,'20% discount and VAT exemption on covered fares.','RA 9994'),
 (3,'Restaurants, hotels and recreation',20,'20% discount and VAT exemption on the senior citizen''s own consumption.','RA 9994'),
 (5,'Funeral and burial services',20,'20% discount and VAT exemption.','RA 9994'),
 (4,'Basic necessities and prime commodities',5,'Special discount subject to a weekly purchase cap set by DTI/DA.','RA 9994 and DTI-DA joint issuances'),
 (4,'Water and electricity',5,'Applies to a household meter in the senior citizen''s name within consumption limits (100 kWh, 30 cubic meters).','RA 9994');
