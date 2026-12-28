import XCTest

final class PlaybackTest: XCTestCase {
    private func capture(_ name: String) {
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }

    func testLibrarySettingsAndServers() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launch()
        let settings = app.buttons["Settings"]
        XCTAssertTrue(settings.waitForExistence(timeout: 12))
        settings.tap()
        let add = app.buttons["Add a server…"].firstMatch
        XCTAssertTrue(add.waitForExistence(timeout: 6))
        capture("Library settings")
        if !add.isHittable { app.swipeUp(velocity: .slow) }
        add.tap()
        XCTAssertTrue(app.textFields["Server address"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["Continue"].isEnabled)
        capture("Jellyfin")
        app.buttons["Plex"].firstMatch.tap()
        XCTAssertTrue(app.buttons["Sign in with Plex"].waitForExistence(timeout: 5))
        capture("Plex")
        app.buttons["Cancel"].tap()
        XCTAssertTrue(add.waitForExistence(timeout: 5))
        app.swipeUp()
        capture("Watching")
        app.swipeDown()
        let back = app.buttons["Library"]
        if !back.isHittable { app.swipeDown() }
        back.tap()
        XCTAssertTrue(settings.waitForExistence(timeout: 5))
    }

    func testMovie() throws {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launch()
        func point(_ x: CGFloat, _ y: CGFloat) -> XCUICoordinate {
            app.coordinate(withNormalizedOffset: CGVector(dx: x, dy: y))
        }
        let movie = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Mizune Playback Test")).firstMatch
        XCTAssertTrue(movie.waitForExistence(timeout: 20), "Run ios/Tests/playback.sh to supply the sample video.")
        let installing = app.staticTexts["Installing the Japanese dictionary…"]
        XCTAssertTrue(installing.waitForNonExistence(timeout: 180))
        capture("Library")
        movie.tap()
        let first = app.textViews["ご飯を食べた。"]
        XCTAssertTrue(first.waitForExistence(timeout: 15))
        first.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap() // 食
        let word = app.staticTexts["食べる"].firstMatch
        XCTAssertTrue(word.waitForExistence(timeout: 5))
        let save = app.buttons["Save"]
        let full = app.buttons["Save 食べる"].firstMatch
        if full.exists {
            point(0.7, 0.52).press(forDuration: 0.05, thenDragTo: point(0.7, 0.86))
        }
        XCTAssertTrue(save.waitForExistence(timeout: 3))
        capture("Simple")
        let settings = app.buttons["Playback settings"]
        XCTAssertTrue(settings.waitForExistence(timeout: 4))
        point(0.7, 0.84).press(forDuration: 0.05, thenDragTo: point(0.7, 0.51))
        XCTAssertTrue(full.waitForExistence(timeout: 4))
        capture("Dictionary")
        point(0.7, 0.52).press(forDuration: 0.05, thenDragTo: point(0.7, 0.86))
        XCTAssertTrue(save.waitForExistence(timeout: 4))
        settings.tap()
        XCTAssertTrue(app.buttons["Done"].waitForExistence(timeout: 4))
        capture("Player options")
        app.buttons["Timing"].firstMatch.tap()
        capture("Timing")
        app.buttons["Add subtitles…"].firstMatch.tap()
        XCTAssertTrue(app.buttons["Add study subtitles"].waitForExistence(timeout: 5))
        app.buttons["Done"].tap()
        XCUIDevice.shared.orientation = .landscapeLeft
        defer { XCUIDevice.shared.orientation = .portrait }
        XCTAssertTrue(settings.waitForExistence(timeout: 4))
        XCTAssertTrue(word.exists)
        XCTAssertGreaterThan(app.frame.width, app.frame.height)
        XCTAssertGreaterThan(word.frame.midX, app.frame.midX)
        capture("Landscape")
        settings.tap()
        XCTAssertTrue(app.buttons["Done"].waitForExistence(timeout: 4))
        capture("Landscape options")
        app.buttons["Done"].tap()
        let divider = app.descendants(matching: .any)["Study panel divider"].firstMatch
        XCTAssertTrue(divider.waitForExistence(timeout: 4))
        let centre = CGVector(dx: 0.5, dy: 0.5)
        divider.coordinate(withNormalizedOffset: centre).press(forDuration: 0.1, thenDragTo: point(0.94, 0.5))
        XCTAssertTrue(save.waitForNonExistence(timeout: 4))
        XCTAssertTrue(first.waitForExistence(timeout: 4))
        capture("Hidden panel")
        first.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        XCTAssertTrue(save.waitForExistence(timeout: 4))
        capture("Over video")
        point(0.19, 0.35).tap()
        XCTAssertTrue(save.waitForNonExistence(timeout: 4))
        divider.coordinate(withNormalizedOffset: centre).press(forDuration: 0.1, thenDragTo: point(0.59, 0.5))
        XCTAssertTrue(save.waitForExistence(timeout: 4))
        XCUIDevice.shared.orientation = .portrait
        XCTAssertTrue(first.waitForExistence(timeout: 4))
        point(0.86, 0.6).press(forDuration: 0.05, thenDragTo: point(0.15, 0.6))
        XCTAssertTrue(app.textViews["明日は何をする？"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.alerts.firstMatch.exists)
    }
}
