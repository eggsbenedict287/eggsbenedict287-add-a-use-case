package team.projectpulse.system.exception;

/**
 * UC-STU-deactivate-student extension 3a2: the student named is already deactivated, so nothing changes.
 */
public class StudentAlreadyDeactivatedException extends RuntimeException {

    public StudentAlreadyDeactivatedException(String message) {
        super(message);
    }

}
